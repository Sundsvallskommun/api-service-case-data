package se.sundsvall.casedata.integration.partyoverview;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

import static org.assertj.core.api.Assertions.assertThat;

class PartyOverviewPropertiesTest {

	@Test
	void defaults() {
		final var properties = bind(Map.of("integration.party-overview.namespaces[0]", "SBK_MEX"));

		assertThat(properties.namespaces()).containsExactly("SBK_MEX");
		assertThat(properties.relay().enabled()).isTrue();
		assertThat(properties.relay().batchSize()).isEqualTo(500);
		assertThat(properties.relay().maximumRunTime()).isEqualTo(Duration.ofMinutes(4));
		assertThat(properties.relay().unhealthyAfter()).isEqualTo(Duration.ofMinutes(15));
	}

	@Test
	void relayTurnedOff() {
		assertThat(bind(Map.of("integration.party-overview.relay.enabled", "false")).relay().enabled()).isFalse();
	}

	@Test
	void publishes() {
		final var properties = new PartyOverviewProperties(List.of("SBK_MEX"), null);

		assertThat(properties.publishes("SBK_MEX")).isTrue();
		assertThat(properties.publishes("SBK_PARKING_PERMIT")).isFalse();
		assertThat(properties.publishes(null)).isFalse();
		assertThat(new PartyOverviewProperties(null, null).publishes("SBK_MEX")).isFalse();
	}

	private static PartyOverviewProperties bind(final Map<String, String> values) {
		return new Binder(new MapConfigurationPropertySource(values)).bindOrCreate("integration.party-overview", PartyOverviewProperties.class);
	}
}
