package se.sundsvall.casedata.integration.db.model;

import generated.se.sundsvall.partyoverview.Activity;
import generated.se.sundsvall.partyoverview.PerformedBy;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Random;
import org.hamcrest.MatcherAssert;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static com.google.code.beanmatchers.BeanMatchers.hasValidBeanConstructor;
import static com.google.code.beanmatchers.BeanMatchers.hasValidBeanEquals;
import static com.google.code.beanmatchers.BeanMatchers.hasValidBeanHashCode;
import static com.google.code.beanmatchers.BeanMatchers.hasValidGettersAndSetters;
import static com.google.code.beanmatchers.BeanMatchers.registerValueGenerator;
import static java.time.OffsetDateTime.now;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.CoreMatchers.allOf;

class PartyOverviewOutboxEntityTest {

	@BeforeAll
	static void setup() {
		registerValueGenerator(() -> now().plusDays(new Random().nextInt()), OffsetDateTime.class);
		registerValueGenerator(() -> List.of(new Activity().withType(String.valueOf(new Random().nextInt()))), List.class);
	}

	@Test
	void testBean() {
		MatcherAssert.assertThat(PartyOverviewOutboxEntity.class, allOf(
			hasValidBeanConstructor(),
			hasValidGettersAndSetters(),
			hasValidBeanHashCode(),
			hasValidBeanEquals()));
	}

	@Test
	void builder() {
		final var activities = List.of(new Activity().withType("UPDATED").withOccurredAt(now()));
		final var created = now();

		final var bean = PartyOverviewOutboxEntity.builder()
			.withId(1L)
			.withObjectType("ERRAND")
			.withObjectId("123")
			.withMunicipalityId("2281")
			.withActivities(activities)
			.withVersion(7L)
			.withCreated(created)
			.build();

		assertThat(bean).hasNoNullFieldsOrProperties();
		assertThat(bean.getId()).isEqualTo(1L);
		assertThat(bean.getObjectType()).isEqualTo("ERRAND");
		assertThat(bean.getObjectId()).isEqualTo("123");
		assertThat(bean.getMunicipalityId()).isEqualTo("2281");
		assertThat(bean.getActivities()).isEqualTo(activities);
		assertThat(bean.getVersion()).isEqualTo(7L);
		assertThat(bean.getCreated()).isEqualTo(created);
	}

	@Test
	void toStringLeavesOutWhoPerformedTheActivities() {
		final var bean = PartyOverviewOutboxEntity.builder()
			.withObjectId("123")
			.withActivities(List.of(new Activity().withType("UPDATED").withPerformedBy(new PerformedBy().withType("AD_ACCOUNT").withValue("joe01doe"))))
			.build();

		assertThat(bean.toString()).contains("123").doesNotContain("joe01doe", "activities");
	}

	@Test
	void testNoDirtOnCreatedBean() {
		assertThat(PartyOverviewOutboxEntity.builder().build()).hasAllNullFieldsOrProperties();
		assertThat(new PartyOverviewOutboxEntity()).hasAllNullFieldsOrProperties();
	}
}
