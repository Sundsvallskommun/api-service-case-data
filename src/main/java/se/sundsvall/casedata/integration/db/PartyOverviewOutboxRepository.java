package se.sundsvall.casedata.integration.db;

import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import se.sundsvall.casedata.integration.db.model.PartyOverviewOutboxEntity;

public interface PartyOverviewOutboxRepository extends JpaRepository<PartyOverviewOutboxEntity, Long> {

	/**
	 * The rows of one object type written after the given row, in the order they were written, from which the relay
	 * picks the objects to publish. Reads only the ids, not the activities.
	 */
	List<WaitingRow> findByObjectTypeAndIdGreaterThanOrderByIdAsc(String objectType, Long id, Limit limit);

	/**
	 * The rows of one object, in the order they were written, read through the index on object type and id.
	 */
	List<PartyOverviewOutboxEntity> findByObjectTypeAndObjectIdOrderByIdAsc(String objectType, String objectId);

	/**
	 * The oldest row still waiting, which the health indicator goes by.
	 */
	Optional<PartyOverviewOutboxEntity> findFirstByOrderByIdAsc();

	/**
	 * A row waiting in the outbox, without its activities.
	 *
	 * @param id       the id of the row
	 * @param objectId the id of the object the row is for
	 */
	record WaitingRow(Long id, String objectId) {
	}
}
