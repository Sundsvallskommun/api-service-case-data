package se.sundsvall.casedata.service.scheduler.partyoverview;

import net.javacrumbs.shedlock.core.LockProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * When there is a runner, and so when the relay runs.
 */
class PartyOverviewOutboxPublisherRunnerConditionTest {

	private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
		.withBean(PartyOverviewOutboxPublisher.class, () -> mock(PartyOverviewOutboxPublisher.class))
		.withBean(LockProvider.class, () -> mock(LockProvider.class))
		.withUserConfiguration(PartyOverviewOutboxPublisherRunner.class)
		.withPropertyValues(
			"scheduler.party-overview-outbox-publisher.cron=0 0 0 1 1 *",
			"scheduler.party-overview-outbox-publisher.name=party_overview_outbox_publisher",
			"scheduler.party-overview-outbox-publisher.shedlock-lock-at-most-for=PT5M");

	@ParameterizedTest
	@CsvSource({
		"true, true, true",
		"true, false, false",
		"false, true, false",
		"false, false, false"
	})
	void runsOnlyWhenBothRabbitMqAndTheRelayAreOn(final boolean rabbitMq, final boolean relay, final boolean expected) {
		contextRunner
			.withPropertyValues("dept44.rabbitmq.enabled=" + rabbitMq, "integration.party-overview.outbox-publisher.enabled=" + relay)
			.run(context -> assertThat(context.getBeansOfType(PartyOverviewOutboxPublisherRunner.class)).hasSize(expected ? 1 : 0));
	}

	@Test
	void theRelayIsOnWhenItsPropertyIsMissing() {
		contextRunner
			.withPropertyValues("dept44.rabbitmq.enabled=true")
			.run(context -> assertThat(context).hasSingleBean(PartyOverviewOutboxPublisherRunner.class));
	}
}
