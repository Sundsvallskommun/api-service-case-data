package se.sundsvall.casedata.integration.partyoverview;

import java.time.Duration;
import java.util.Optional;
import java.util.Set;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * How errands are published to party-overview.
 *
 * @param namespaces      the namespaces whose errands are published. A change in another namespace writes no outbox
 *                        row, except a deletion
 * @param outboxPublisher how the outbox publisher runs
 */
@ConfigurationProperties("integration.party-overview")
public record PartyOverviewProperties(Set<String> namespaces, @DefaultValue OutboxPublisher outboxPublisher) {

	/**
	 * Whether the outbox publisher runs at all is {@code integration.party-overview.outbox-publisher.enabled}, a
	 * condition on {@code PartyOverviewOutboxPublisherRunner}.
	 *
	 * @param batchSize      how many of the oldest rows a run reads at a time to pick the errands to publish
	 * @param maximumRunTime how long a run goes on, kept below the lock's lockAtMostFor
	 * @param unhealthyAfter how old the oldest waiting row may get before the health indicator turns DOWN
	 */
	public record OutboxPublisher(
		@DefaultValue("500") int batchSize,
		@DefaultValue("PT4M") Duration maximumRunTime,
		@DefaultValue("PT15M") Duration unhealthyAfter) {
	}

	/**
	 * Whether errands in the namespace are published.
	 */
	public boolean publishes(final String namespace) {
		return namespace != null && Optional.ofNullable(namespaces).orElse(Set.of()).contains(namespace);
	}
}
