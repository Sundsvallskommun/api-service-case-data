package se.sundsvall.casedata.service.scheduler.partyoverview;

import java.time.OffsetDateTime;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.stereotype.Component;
import se.sundsvall.casedata.integration.db.PartyOverviewOutboxRepository;
import se.sundsvall.casedata.integration.db.model.PartyOverviewOutboxEntity;
import se.sundsvall.casedata.integration.partyoverview.PartyOverviewProperties;

import static java.time.ZoneId.systemDefault;

/**
 * DOWN when the oldest row waiting in the party-overview outbox is older than
 * {@code integration.party-overview.outbox-publisher.unhealthy-after}. Shows that publishing has stopped, for example
 * because the
 * broker returns the messages, the relay is turned off or RabbitMQ is turned off. The rows are written in all three
 * cases, so the indicator is there whether RabbitMQ is on or not.
 */
@Component("partyOverviewOutbox")
public class PartyOverviewOutboxHealthIndicator implements HealthIndicator {

	private final PartyOverviewOutboxRepository outboxRepository;
	private final PartyOverviewProperties properties;

	public PartyOverviewOutboxHealthIndicator(final PartyOverviewOutboxRepository outboxRepository, final PartyOverviewProperties properties) {
		this.outboxRepository = outboxRepository;
		this.properties = properties;
	}

	@Override
	public Health health() {
		final var unhealthyAfter = properties.outboxPublisher().unhealthyAfter();

		return outboxRepository.findFirstByOrderByIdAsc()
			.map(PartyOverviewOutboxEntity::getCreated)
			.filter(created -> created.isBefore(OffsetDateTime.now(systemDefault()).minus(unhealthyAfter)))
			.map(created -> Health.down()
				.withDetail("reason", "The oldest row in the party-overview outbox was written at %s, more than %s ago".formatted(created, unhealthyAfter))
				.build())
			.orElseGet(() -> Health.up().build());
	}
}
