package se.sundsvall.casedata.integration.partyoverview;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * How errands are published to party-overview.
 *
 * @param namespaces the namespaces whose errands are published. A change in another namespace writes no outbox row,
 *                   except a deletion
 * @param relay      how the relay runs
 */
@ConfigurationProperties("integration.party-overview")
public record PartyOverviewProperties(List<String> namespaces, @DefaultValue Relay relay) {

	/**
	 * @param enabled        whether the relay runs. When off, the outbox rows are still written and are published in
	 *                       order once it is turned on again
	 * @param batchSize      how many of the oldest rows a run reads at a time to pick the errands to publish
	 * @param maximumRunTime how long a run goes on, kept below the lock's lockAtMostFor
	 * @param unhealthyAfter how old the oldest waiting row may get before the health indicator turns DOWN
	 */
	public record Relay(
		@DefaultValue("true") boolean enabled,
		@DefaultValue("500") int batchSize,
		@DefaultValue("PT4M") Duration maximumRunTime,
		@DefaultValue("PT15M") Duration unhealthyAfter) {
	}

	/**
	 * Whether errands in the namespace are published.
	 */
	public boolean publishes(final String namespace) {
		return namespace != null && Optional.ofNullable(namespaces).orElse(List.of()).contains(namespace);
	}
}
