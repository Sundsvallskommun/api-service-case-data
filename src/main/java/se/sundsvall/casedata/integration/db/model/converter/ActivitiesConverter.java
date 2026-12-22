package se.sundsvall.casedata.integration.db.model.converter;

import generated.se.sundsvall.partyoverview.Activity;
import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;
import java.util.List;
import java.util.Optional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * Stores the activities of an outbox row as a JSON array, in the format they are published in.
 */
@Converter
public class ActivitiesConverter implements AttributeConverter<List<Activity>, String> {

	private static final JsonMapper JSON_MAPPER = JsonMapper.builder().build();
	private static final TypeReference<List<Activity>> ACTIVITIES = new TypeReference<>() {};

	@Override
	public String convertToDatabaseColumn(final List<Activity> activities) {
		return JSON_MAPPER.writeValueAsString(Optional.ofNullable(activities).orElseGet(List::of));
	}

	@Override
	public List<Activity> convertToEntityAttribute(final String json) {
		return Optional.ofNullable(json)
			.map(value -> JSON_MAPPER.readValue(value, ACTIVITIES))
			.orElseGet(List::of);
	}
}
