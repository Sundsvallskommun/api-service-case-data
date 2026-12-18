package se.sundsvall.casedata.integration.db;

import generated.se.sundsvall.partyoverview.Activity;
import generated.se.sundsvall.partyoverview.PerformedBy;
import java.time.OffsetDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.Limit;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.jdbc.Sql;
import se.sundsvall.casedata.api.filter.IncomingRequestFilter;
import se.sundsvall.casedata.integration.db.PartyOverviewOutboxRepository.WaitingRow;
import se.sundsvall.casedata.integration.db.config.JaversConfiguration;
import se.sundsvall.casedata.integration.db.listeners.ErrandListener;
import se.sundsvall.casedata.integration.db.model.PartyOverviewOutboxEntity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase.Replace.NONE;

@DataJpaTest
@Import(value = {
	JaversConfiguration.class, ErrandListener.class, IncomingRequestFilter.class
})
@AutoConfigureTestDatabase(replace = NONE)
@ActiveProfiles("junit")
@Sql({
	"/db/scripts/truncate.sql"
})
class PartyOverviewOutboxRepositoryTest {

	@Autowired
	private PartyOverviewOutboxRepository repository;

	@Autowired
	private JdbcTemplate jdbcTemplate;

	@Test
	void saveAndRead() {
		final var activity = new Activity().withType("UPDATED").withPerformedBy(new PerformedBy().withType("AD_ACCOUNT").withValue("joe01doe")).withOccurredAt(OffsetDateTime.parse("2026-11-20T10:15:30.123+01:00"));

		final var saved = repository.saveAndFlush(row("123", 7L, activity));

		assertThat(saved.getId()).isNotNull();
		assertThat(saved.getCreated()).isNotNull();
		assertThat(jdbcTemplate.queryForObject("select json_valid(activities) from party_overview_outbox where id = ?", Integer.class, saved.getId())).isOne();
		assertThat(repository.findById(saved.getId())).hasValueSatisfying(row -> {
			assertThat(row.getObjectType()).isEqualTo("ERRAND");
			assertThat(row.getObjectId()).isEqualTo("123");
			assertThat(row.getMunicipalityId()).isEqualTo("2281");
			assertThat(row.getVersion()).isEqualTo(7L);
			assertThat(row.getActivities()).singleElement().satisfies(read -> {
				assertThat(read.getType()).isEqualTo("UPDATED");
				assertThat(read.getPerformedBy()).isEqualTo(activity.getPerformedBy());
				assertThat(read.getOccurredAt().toInstant()).isEqualTo(activity.getOccurredAt().toInstant());
			});
		});
	}

	@Test
	void findTheOldestRowsAndTheRowsOfAnErrand() {
		final var first = repository.saveAndFlush(row("123", null));
		final var second = repository.saveAndFlush(row("456", null));
		final var third = repository.saveAndFlush(row("123", 8L));

		assertThat(repository.findByObjectTypeAndIdGreaterThanOrderByIdAsc("ERRAND", 0L, Limit.of(2)))
			.containsExactly(new WaitingRow(first.getId(), "123"), new WaitingRow(second.getId(), "456"));
		assertThat(repository.findByObjectTypeAndIdGreaterThanOrderByIdAsc("ERRAND", second.getId(), Limit.of(2)))
			.containsExactly(new WaitingRow(third.getId(), "123"));
		assertThat(repository.findByObjectTypeAndIdGreaterThanOrderByIdAsc("ASSET", 0L, Limit.of(2))).isEmpty();
		assertThat(repository.findByObjectTypeAndObjectIdOrderByIdAsc("ERRAND", "123")).extracting(PartyOverviewOutboxEntity::getId).containsExactly(first.getId(), third.getId());
		assertThat(repository.findByObjectTypeAndObjectIdOrderByIdAsc("ASSET", "123")).isEmpty();
		assertThat(repository.findFirstByOrderByIdAsc()).hasValueSatisfying(row -> assertThat(row.getId()).isEqualTo(first.getId()));
	}

	@Test
	void findFirstWhenEmpty() {
		assertThat(repository.findFirstByOrderByIdAsc()).isEmpty();
	}

	private static PartyOverviewOutboxEntity row(final String errandId, final Long version, final Activity... activities) {
		return PartyOverviewOutboxEntity.builder()
			.withObjectType("ERRAND")
			.withObjectId(errandId)
			.withMunicipalityId("2281")
			.withVersion(version)
			.withActivities(List.of(activities))
			.build();
	}
}
