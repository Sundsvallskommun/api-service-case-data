package se.sundsvall.casedata.service.scheduler.partyoverview;

import java.time.Duration;
import java.util.List;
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
import se.sundsvall.casedata.integration.partyoverview.PartyOverviewProperties;
import se.sundsvall.casedata.service.partyoverview.PartyOverviewOutboxCommitted;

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
class PartyOverviewRelayRunnerTest {

	private static final String LOCK_NAME = "party_overview_relay";
	private static final String EVERY_SECOND = "* * * * * *";
	private static final String ONCE_A_YEAR = "0 0 0 1 1 *";

	@Mock
	private PartyOverviewRelay relayMock;

	@Mock
	private LockProvider lockProviderMock;

	@Mock
	private SimpleLock lockMock;

	@Captor
	private ArgumentCaptor<LockConfiguration> lockConfigurationCaptor;

	private PartyOverviewRelayRunner runner;

	@AfterEach
	void tearDown() {
		runner.destroy();
	}

	private PartyOverviewRelayRunner runner(final boolean enabled) {
		return runner(enabled, ONCE_A_YEAR);
	}

	private PartyOverviewRelayRunner runner(final boolean enabled, final String cron) {
		final var properties = new PartyOverviewProperties(List.of("SBK_MEX"), new PartyOverviewProperties.Relay(enabled, 500, Duration.ofMinutes(4), Duration.ofMinutes(15)));
		runner = new PartyOverviewRelayRunner(relayMock, properties, lockProviderMock, cron, LOCK_NAME, "PT5M");
		return runner;
	}

	@Test
	void runsTheRelayAfterCommitWithTheLock() {
		when(lockProviderMock.lock(any())).thenReturn(Optional.of(lockMock));

		runner(true).onOutboxCommitted(new PartyOverviewOutboxCommitted());

		verify(relayMock, timeout(5000)).relay();
		verify(lockMock, timeout(5000)).unlock();
		verify(lockProviderMock).lock(lockConfigurationCaptor.capture());
		assertThat(lockConfigurationCaptor.getValue().getName()).isEqualTo(LOCK_NAME);
		assertThat(lockConfigurationCaptor.getValue().getLockAtMostFor()).isEqualTo(Duration.ofMinutes(5));
		assertThat(lockConfigurationCaptor.getValue().getLockAtLeastFor()).isZero();
	}

	@Test
	void runsTheRelayOnTheScheduleWithTheLockOnceTheServiceIsReady() {
		when(lockProviderMock.lock(any())).thenReturn(Optional.of(lockMock));
		final var everySecond = runner(true, EVERY_SECOND);

		// Not before the service is ready
		verify(relayMock, after(1500).never()).relay();

		everySecond.scheduleRuns();

		verify(relayMock, timeout(5000).atLeastOnce()).relay();
		verify(lockProviderMock, timeout(5000).atLeastOnce()).lock(lockConfigurationCaptor.capture());
		assertThat(lockConfigurationCaptor.getValue().getName()).isEqualTo(LOCK_NAME);
	}

	@Test
	void theScheduledRunTriesAgainWhileTheRunsAfterCommitArePaused() {
		when(lockProviderMock.lock(any())).thenReturn(Optional.of(lockMock));
		lenient().when(relayMock.isPaused()).thenReturn(true);

		runner(true).runOnSchedule();

		verify(relayMock).relay();
		verify(lockMock).unlock();
		verifyNoMoreInteractions(relayMock);
	}

	@Test
	void skipsTheRunWhenTheLockIsHeld() {
		when(lockProviderMock.lock(any())).thenReturn(Optional.empty());

		runner(true).runAfterCommit();

		verify(lockProviderMock).lock(any());
		verify(relayMock).isPaused();
		verifyNoMoreInteractions(relayMock);
		verifyNoInteractions(lockMock);
	}

	@Test
	void skipsTheRunAfterCommitWhenTheRelayIsTurnedOff() {
		runner(false).runAfterCommit();

		verifyNoInteractions(relayMock, lockProviderMock);
	}

	@Test
	void skipsTheRunAfterCommitWhileTheRunsAfterCommitArePaused() {
		when(relayMock.isPaused()).thenReturn(true);

		runner(true).runAfterCommit();

		verify(relayMock).isPaused();
		verifyNoMoreInteractions(relayMock);
		verifyNoInteractions(lockProviderMock);
	}

	@Test
	void skipsARunAfterCommitThatWaitedWhileTheRunBeforeItFailed() throws InterruptedException {
		final var running = new CountDownLatch(1);
		final var fail = new CountDownLatch(1);
		when(lockProviderMock.lock(any())).thenReturn(Optional.of(lockMock));
		// The first run fails and pauses the runs after commit while the second one waits
		when(relayMock.isPaused()).thenReturn(false, true);
		doAnswer(_ -> {
			running.countDown();
			assertThat(fail.await(5, SECONDS)).isTrue();
			return null;
		}).when(relayMock).relay();

		final var commits = runner(true);
		commits.onOutboxCommitted(new PartyOverviewOutboxCommitted());
		assertThat(running.await(5, SECONDS)).isTrue();
		commits.onOutboxCommitted(new PartyOverviewOutboxCommitted());
		fail.countDown();

		verify(relayMock, timeout(5000).times(2)).isPaused();
		verify(relayMock).relay();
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
		}).doNothing().when(relayMock).relay();

		final var commits = runner(true);
		commits.onOutboxCommitted(new PartyOverviewOutboxCommitted());
		assertThat(running.await(5, SECONDS)).isTrue();
		commits.onOutboxCommitted(new PartyOverviewOutboxCommitted());
		commits.onOutboxCommitted(new PartyOverviewOutboxCommitted());
		commits.onOutboxCommitted(new PartyOverviewOutboxCommitted());
		finish.countDown();

		// The run in progress, and one that covers the three commits
		verify(relayMock, timeout(5000).times(2)).relay();
		verify(relayMock, after(500).times(2)).relay();
	}

	@Test
	void aCommitWhileStoppingIsLeftToTheNextStart() {
		final var stopped = runner(true);
		stopped.destroy();

		assertThatNoException().isThrownBy(() -> stopped.onOutboxCommitted(new PartyOverviewOutboxCommitted()));

		verifyNoInteractions(relayMock, lockProviderMock);
	}

	@Test
	void aFailedRunIsLeftToTheScheduledRun() {
		when(lockProviderMock.lock(any())).thenReturn(Optional.of(lockMock));
		doThrow(new IllegalStateException("Failure")).when(relayMock).relay();

		assertThatNoException().isThrownBy(() -> runner(true).runAfterCommit());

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
		}).when(relayMock).relay();

		final var stopping = runner(true);
		stopping.onOutboxCommitted(new PartyOverviewOutboxCommitted());
		assertThat(running.await(5, SECONDS)).isTrue();

		stopping.destroy();

		verify(lockMock).unlock();
	}
}
