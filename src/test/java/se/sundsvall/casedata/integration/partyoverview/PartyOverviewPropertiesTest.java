package se.sundsvall.casedata.integration.partyoverview;

import java.time.Duration;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

import static org.assertj.core.api.Assertions.assertThat;

class PartyOverviewPropertiesTest {

	@Test
	void defaults() {
		final var properties = bind(Map.of("integration.party-overview.namespaces[0]", "SBK_MEX"));

		assertThat(properties.namespaces()).containsExactly("SBK_MEX");
		assertThat(properties.outboxPublisher().batchSize()).isEqualTo(500);
		assertThat(properties.outboxPublisher().maximumRunTime()).isEqualTo(Duration.ofMinutes(4));
		assertThat(properties.outboxPublisher().unhealthyAfter()).isEqualTo(Duration.ofMinutes(15));
	}

	@Test
	void publishes() {
		final var properties = new PartyOverviewProperties(Set.of("SBK_MEX"), null);

		assertThat(properties.publishes("SBK_MEX")).isTrue();
		assertThat(properties.publishes("SBK_PARKING_PERMIT")).isFalse();
		assertThat(properties.publishes(null)).isFalse();
		assertThat(new PartyOverviewProperties(null, null).publishes("SBK_MEX")).isFalse();
	}

	private static PartyOverviewProperties bind(final Map<String, String> values) {
		return new Binder(new MapConfigurationPropertySource(values)).bindOrCreate("integration.party-overview", PartyOverviewProperties.class);
	}
}
