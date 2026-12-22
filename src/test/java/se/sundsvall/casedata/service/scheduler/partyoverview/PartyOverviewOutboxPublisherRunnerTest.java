package se.sundsvall.casedata.service.scheduler.partyoverview;

import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import net.javacrumbs.shedlock.core.LockConfiguration;
import net.javacrumbs.shedlock.core.LockProvider;
import net.javacrumbs.shedlock.core.SimpleLock;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.after;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PartyOverviewOutboxPublisherRunnerTest {

	private static final String LOCK_NAME = "party_overview_outbox_publisher";
	private static final String EVERY_SECOND = "* * * * * *";
	private static final String ONCE_A_YEAR = "0 0 0 1 1 *";

	@Mock
	private PartyOverviewOutboxPublisher outboxPublisherMock;

	@Mock
	private LockProvider lockProviderMock;

	@Mock
	private SimpleLock lockMock;

	@Captor
	private ArgumentCaptor<LockConfiguration> lockConfigurationCaptor;

	private PartyOverviewOutboxPublisherRunner runner;

	@AfterEach
	void tearDown() {
		runner.destroy();
	}

	private PartyOverviewOutboxPublisherRunner runner() {
		return runner(ONCE_A_YEAR);
	}

	private PartyOverviewOutboxPublisherRunner runner(final String cron) {
		runner = new PartyOverviewOutboxPublisherRunner(outboxPublisherMock, lockProviderMock, cron, LOCK_NAME, "PT5M");
		return runner;
	}

	@Test
	void runsTheRelayAfterCommitWithTheLock() {
		when(lockProviderMock.lock(any())).thenReturn(Optional.of(lockMock));

		runner().onErrandCommitted();

		verify(outboxPublisherMock, timeout(5000)).publishWaiting();
		verify(lockMock, timeout(5000)).unlock();
		verify(lockProviderMock).lock(lockConfigurationCaptor.capture());
		assertThat(lockConfigurationCaptor.getValue().getName()).isEqualTo(LOCK_NAME);
		assertThat(lockConfigurationCaptor.getValue().getLockAtMostFor()).isEqualTo(Duration.ofMinutes(5));
		assertThat(lockConfigurationCaptor.getValue().getLockAtLeastFor()).isZero();
	}

	@Test
	void runsTheRelayOnTheScheduleWithTheLockOnceTheServiceIsReady() {
		when(lockProviderMock.lock(any())).thenReturn(Optional.of(lockMock));
		final var everySecond = runner(EVERY_SECOND);

		// Not before the service is ready
		verify(outboxPublisherMock, after(1500).never()).publishWaiting();

		everySecond.scheduleRuns();

		verify(outboxPublisherMock, timeout(5000).atLeastOnce()).publishWaiting();
		verify(lockProviderMock, timeout(5000).atLeastOnce()).lock(lockConfigurationCaptor.capture());
		assertThat(lockConfigurationCaptor.getValue().getName()).isEqualTo(LOCK_NAME);
	}

	@Test
	void theScheduledRunTriesAgainWhileTheRunsAfterCommitArePaused() {
		when(lockProviderMock.lock(any())).thenReturn(Optional.of(lockMock));
		lenient().when(outboxPublisherMock.isPaused()).thenReturn(true);

		runner().runOnSchedule();

		verify(outboxPublisherMock).publishWaiting();
		verify(lockMock).unlock();
		verifyNoMoreInteractions(outboxPublisherMock);
	}

	@Test
	void skipsTheRunWhenTheLockIsHeld() {
		when(lockProviderMock.lock(any())).thenReturn(Optional.empty());

		runner().runAfterCommit();

		verify(lockProviderMock).lock(any());
		verify(outboxPublisherMock).isPaused();
		verifyNoMoreInteractions(outboxPublisherMock);
		verifyNoInteractions(lockMock);
	}

	@Test
	void skipsTheRunAfterCommitWhileTheRunsAfterCommitArePaused() {
		when(outboxPublisherMock.isPaused()).thenReturn(true);

		runner().runAfterCommit();

		verify(outboxPublisherMock).isPaused();
		verifyNoMoreInteractions(outboxPublisherMock);
		verifyNoInteractions(lockProviderMock);
	}

	@Test
	void skipsARunAfterCommitThatWaitedWhileTheRunBeforeItFailed() throws InterruptedException {
		final var running = new CountDownLatch(1);
		final var fail = new CountDownLatch(1);
		when(lockProviderMock.lock(any())).thenReturn(Optional.of(lockMock));
		// The first run fails and pauses the runs after commit while the second one waits
		when(outboxPublisherMock.isPaused()).thenReturn(false, true);
		doAnswer(_ -> {
			running.countDown();
			assertThat(fail.await(5, SECONDS)).isTrue();
			return null;
		}).when(outboxPublisherMock).publishWaiting();

		final var commits = runner();
		commits.onErrandCommitted();
		assertThat(running.await(5, SECONDS)).isTrue();
		commits.onErrandCommitted();
		fail.countDown();

		verify(outboxPublisherMock, timeout(5000).times(2)).isPaused();
		verify(outboxPublisherMock).publishWaiting();
		verify(lockProviderMock).lock(any());
	}

	@Test
	void dropsTheRunsAfterCommitWhileOneWaits() throws InterruptedException {
		final var running = new CountDownLatch(1);
		final var finish = new CountDownLatch(1);
		when(lockProviderMock.lock(any())).thenReturn(Optional.of(lockMock));
		doAnswer(_ -> {
			running.countDown();
			assertThat(finish.await(5, SECONDS)).isTrue();
			return null;
		}).doNothing().when(outboxPublisherMock).publishWaiting();

		final var commits = runner();
		commits.onErrandCommitted();
		assertThat(running.await(5, SECONDS)).isTrue();
		commits.onErrandCommitted();
		commits.onErrandCommitted();
		commits.onErrandCommitted();
		finish.countDown();

		// The run in progress, and one that covers the three commits
		verify(outboxPublisherMock, timeout(5000).times(2)).publishWaiting();
		verify(outboxPublisherMock, after(500).times(2)).publishWaiting();
	}

	@Test
	void aCommitWhileStoppingIsLeftToTheNextStart() {
		final var stopped = runner();
		stopped.destroy();

		assertThatNoException().isThrownBy(stopped::onErrandCommitted);

		verifyNoInteractions(outboxPublisherMock, lockProviderMock);
	}

	@Test
	void aFailedRunIsLeftToTheScheduledRun() {
		when(lockProviderMock.lock(any())).thenReturn(Optional.of(lockMock));
		doThrow(new IllegalStateException("Failure")).when(outboxPublisherMock).publishWaiting();

		assertThatNoException().isThrownBy(() -> runner().runAfterCommit());

		verify(lockMock).unlock();
	}

	@Test
	void stoppingInterruptsARunAndWaitsForItToReleaseTheLock() throws InterruptedException {
		final var running = new CountDownLatch(1);
		when(lockProviderMock.lock(any())).thenReturn(Optional.of(lockMock));
		doAnswer(_ -> {
			running.countDown();
			// A run that stops when its thread is interrupted, as the relay does
			try {
				new CountDownLatch(1).await(5, SECONDS);
			} catch (final InterruptedException _) {
				Thread.currentThread().interrupt();
			}
			return null;
		}).when(outboxPublisherMock).publishWaiting();

		final var stopping = runner();
		stopping.onErrandCommitted();
		assertThat(running.await(5, SECONDS)).isTrue();

		stopping.destroy();

		verify(lockMock).unlock();
	}
}
