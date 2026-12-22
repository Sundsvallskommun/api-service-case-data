package se.sundsvall.casedata.service.scheduler.partyoverview;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicBoolean;
import net.javacrumbs.shedlock.core.DefaultLockingTaskExecutor;
import net.javacrumbs.shedlock.core.LockConfiguration;
import net.javacrumbs.shedlock.core.LockProvider;
import net.javacrumbs.shedlock.core.LockingTaskExecutor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.boot.convert.DurationStyle;
import org.springframework.context.event.EventListener;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.scheduling.support.CronTrigger;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;
import se.sundsvall.casedata.service.partyoverview.ErrandChanged;
import se.sundsvall.dept44.requestid.RequestId;

import static org.springframework.transaction.event.TransactionPhase.AFTER_COMMIT;

/**
 * Runs the party-overview relay, {@link PartyOverviewOutboxPublisher}, on a thread of its own: as soon as a transaction
 * that changed an errand has committed, so that the call that changed it never waits for the broker, and on the
 * schedule in {@code scheduler.party-overview-outbox-publisher.cron}, which publishes what the runs after commit did
 * not and tries again after a failed publish.
 * <p>
 * The thread is not the scheduler's that the other scheduled jobs share, so that a long run, as after a broker outage,
 * holds back no other job, and the other jobs keep running one at a time. That is why the scheduled run is not a
 * {@code @Dept44Scheduled}: it cannot be given a scheduler of its own.
 * <p>
 * The thread runs one run at a time. Every run takes the same ShedLock lock and is skipped when it is held, so only one
 * run in all pods publishes at a time. A run after commit is skipped too while the runs after commit are paused after a
 * failed publish. That is checked when the run starts, so that a run that waited while another one failed is skipped as
 * well. At most one run after commit waits: it covers every commit before it starts, so the others are dropped. Nothing
 * is lost by a run that is dropped, skipped or fails, since the scheduled run publishes the rows within a minute.
 * <p>
 * When the pod stops, a run in progress is interrupted, and the relay stops before its next errand. The pod waits for
 * it, so that it releases the lock while the database is still there, and the other pods need not wait for the lock to
 * expire.
 * <p>
 * With {@code integration.party-overview.outbox-publisher.enabled: false} there is no runner, so nothing runs the
 * relay. The rows
 * are still written to the outbox, and are published once it is true again.
 */
@Component
@ConditionalOnProperty(name = "dept44.rabbitmq.enabled", havingValue = "true")
@ConditionalOnProperty(name = "integration.party-overview.outbox-publisher.enabled", havingValue = "true", matchIfMissing = true)
public class PartyOverviewOutboxPublisherRunner implements DisposableBean {

	private static final Logger LOG = LoggerFactory.getLogger(PartyOverviewOutboxPublisherRunner.class);
	private static final int AWAIT_TERMINATION_SECONDS = 10;

	private final PartyOverviewOutboxPublisher outboxPublisher;
	private final LockingTaskExecutor lockingTaskExecutor;
	private final ThreadPoolTaskScheduler thread;
	private final AtomicBoolean runAfterCommitWaits = new AtomicBoolean();
	private final String cron;
	private final String lockName;
	private final Duration lockAtMostFor;

	public PartyOverviewOutboxPublisherRunner(
		final PartyOverviewOutboxPublisher outboxPublisher,
		final LockProvider lockProvider,
		@Value("${scheduler.party-overview-outbox-publisher.cron}") final String cron,
		@Value("${scheduler.party-overview-outbox-publisher.name}") final String lockName,
		@Value("${scheduler.party-overview-outbox-publisher.shedlock-lock-at-most-for}") final String lockAtMostFor) {

		this.outboxPublisher = outboxPublisher;
		this.lockingTaskExecutor = new DefaultLockingTaskExecutor(lockProvider);
		this.cron = cron;
		this.lockName = lockName;
		this.lockAtMostFor = DurationStyle.detectAndParse(lockAtMostFor);
		this.thread = new ThreadPoolTaskScheduler();
		this.thread.setThreadNamePrefix("party-overview-outbox-publisher-");
		this.thread.setPoolSize(1);
		this.thread.setAwaitTerminationSeconds(AWAIT_TERMINATION_SECONDS);
		this.thread.initialize();
	}

	/**
	 * Starts the scheduled runs once the service is ready.
	 */
	@EventListener(ApplicationReadyEvent.class)
	public void scheduleRuns() {
		thread.schedule(this::runOnSchedule, new CronTrigger(cron));
	}

	/**
	 * Hands a run of the relay to the thread, without waiting for it, unless a run after commit already waits. A change in
	 * a namespace without opt-in has written no row, and its run then finds nothing of it to publish.
	 */
	@TransactionalEventListener(classes = ErrandChanged.class, phase = AFTER_COMMIT)
	public void onErrandCommitted() {
		if (!runAfterCommitWaits.compareAndSet(false, true)) {
			return;
		}
		try {
			thread.execute(this::runAfterCommit);
		} catch (final TaskRejectedException _) {
			// The pod is stopping, and the row waits in the outbox for another pod or the next start
			runAfterCommitWaits.set(false);
			LOG.debug("The party-overview outbox publisher is stopping, so no run follows this commit");
		}
	}

	void runAfterCommit() {
		runAfterCommitWaits.set(false);
		if (outboxPublisher.isPaused()) {
			return;
		}
		runWithLock();
	}

	void runOnSchedule() {
		runWithLock();
	}

	private void runWithLock() {
		RequestId.init();
		try {
			lockingTaskExecutor.executeWithLock((Runnable) outboxPublisher::publishWaiting, new LockConfiguration(Instant.now(), lockName, lockAtMostFor, Duration.ZERO));
		} catch (final Exception e) {
			LOG.error("A run of the party-overview outbox publisher failed, and the next scheduled run publishes the rows", e);
		} finally {
			RequestId.reset();
		}
	}

	@Override
	public void destroy() {
		thread.shutdown();
	}
}
