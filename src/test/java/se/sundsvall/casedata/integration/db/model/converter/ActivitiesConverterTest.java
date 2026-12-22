package se.sundsvall.casedata.integration.db.model.converter;

import generated.se.sundsvall.partyoverview.Activity;
import generated.se.sundsvall.partyoverview.PerformedBy;
import java.time.OffsetDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ActivitiesConverterTest {

	private final ActivitiesConverter converter = new ActivitiesConverter();

	@Test
	void roundTrip() {
		final var activities = List.of(
			new Activity().withType("CREATED").withPerformedBy(new PerformedBy().withType("AD_ACCOUNT").withValue("joe01doe")).withOccurredAt(OffsetDateTime.parse("2026-11-20T10:15:30.123+01:00")),
			new Activity().withType("UPDATED").withPerformedBy(new PerformedBy().withType("SYSTEM")).withOccurredAt(OffsetDateTime.parse("2026-11-20T10:16:00Z")));

		final var json = converter.convertToDatabaseColumn(activities);

		assertThat(json).isEqualTo("""
			[{"type":"CREATED","performedBy":{"type":"AD_ACCOUNT","value":"joe01doe"},"occurredAt":"2026-11-20T10:15:30.123+01:00"},\
			{"type":"UPDATED","performedBy":{"type":"SYSTEM"},"occurredAt":"2026-11-20T10:16:00Z"}]""");
		assertThat(converter.convertToEntityAttribute(json))
			.usingRecursiveFieldByFieldElementComparator()
			.extracting(Activity::getType, activity -> activity.getPerformedBy().getType(), activity -> activity.getOccurredAt().toInstant())
			.containsExactly(
				org.assertj.core.groups.Tuple.tuple("CREATED", "AD_ACCOUNT", OffsetDateTime.parse("2026-11-20T10:15:30.123+01:00").toInstant()),
				org.assertj.core.groups.Tuple.tuple("UPDATED", "SYSTEM", OffsetDateTime.parse("2026-11-20T10:16:00Z").toInstant()));
	}

	@Test
	void nullValues() {
		assertThat(converter.convertToDatabaseColumn(null)).isEqualTo("[]");
		assertThat(converter.convertToEntityAttribute(null)).isEmpty();
	}
}
