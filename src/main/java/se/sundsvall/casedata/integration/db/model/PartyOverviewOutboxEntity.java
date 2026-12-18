package se.sundsvall.casedata.integration.db.model;

import generated.se.sundsvall.partyoverview.Activity;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import java.time.OffsetDateTime;
import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.ToString;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.TimeZoneStorage;
import org.hibernate.annotations.TimeZoneStorageType;
import se.sundsvall.casedata.integration.db.model.converter.ActivitiesConverter;

import static org.hibernate.type.SqlTypes.LONG32VARCHAR;

/**
 * A change to an object that is still to be published to party-overview.
 * <p>
 * Written in the same transaction as the change, one row per object and transaction, and removed by the relay once the
 * broker has confirmed the message. The version is set only for a deletion, since the object is gone when the relay
 * runs.
 */
@Entity
@Table(name = "party_overview_outbox",
	indexes = {
		@Index(name = "idx_party_overview_outbox_object_type_object_id", columnList = "object_type, object_id")
	})
@Data
@AllArgsConstructor(access = AccessLevel.PRIVATE)
@NoArgsConstructor
@Builder(setterPrefix = "with")
public class PartyOverviewOutboxEntity {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	@Column(name = "id")
	private Long id;

	@Column(name = "object_type", length = 32, nullable = false)
	private String objectType;

	@Column(name = "object_id", nullable = false)
	private String objectId;

	@Column(name = "municipality_id", length = 4, nullable = false)
	private String municipalityId;

	// Holds who performed each activity, so it is kept out of toString
	@ToString.Exclude
	@Convert(converter = ActivitiesConverter.class)
	@JdbcTypeCode(LONG32VARCHAR)
	@Column(name = "activities", nullable = false, columnDefinition = "longtext")
	private List<Activity> activities;

	@Column(name = "version")
	private Long version;

	@CreationTimestamp
	@Column(name = "created", nullable = false)
	@TimeZoneStorage(TimeZoneStorageType.NORMALIZE)
	private OffsetDateTime created;
}
