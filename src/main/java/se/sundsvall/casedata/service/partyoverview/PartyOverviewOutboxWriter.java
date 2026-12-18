package se.sundsvall.casedata.service.partyoverview;

import generated.se.sundsvall.partyoverview.Activity;
import generated.se.sundsvall.partyoverview.PerformedBy;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import se.sundsvall.casedata.integration.db.PartyOverviewOutboxRepository;
import se.sundsvall.casedata.integration.db.model.PartyOverviewOutboxEntity;
import se.sundsvall.casedata.integration.partyoverview.PartyOverviewProperties;
import se.sundsvall.dept44.support.Identifier;

import static generated.se.sundsvall.partyoverview.ObjectType.ERRAND;
import static java.time.ZoneId.systemDefault;
import static org.apache.commons.lang3.StringUtils.isNotBlank;
import static org.apache.commons.lang3.StringUtils.truncate;
import static org.springframework.transaction.event.TransactionPhase.BEFORE_COMMIT;
import static se.sundsvall.casedata.service.partyoverview.ErrandChanged.ActivityType.DELETED;
import static se.sundsvall.dept44.support.Identifier.Type.AD_ACCOUNT;
import static se.sundsvall.dept44.support.Identifier.Type.PARTY_ID;

/**
 * Writes the outbox row for a changed errand, in the transaction that changed it.
 * <p>
 * Runs before the commit, since Hibernate's entity callbacks may not write. A change in a namespace without opt-in
 * writes no row, but a deletion always writes one, with the version of the errand, since the errand may have been
 * published before the namespace lost its opt-in. All changes to an errand in one transaction go into one row, with one
 * activity each. When the transaction has committed, {@link PartyOverviewOutboxCommitted} is sent so that the relay can
 * run at once.
 * <p>
 * Who performed a change is taken from the identifier of the request ({@code X-Sent-By}): an AD account or a party id,
 * and otherwise {@code SYSTEM}.
 */
@Component
public class PartyOverviewOutboxWriter {

	static final String SYSTEM = "SYSTEM";

	private static final int PERFORMED_BY_VALUE_LENGTH = 255;

	private final PartyOverviewOutboxRepository outboxRepository;
	private final PartyOverviewProperties properties;
	private final ApplicationEventPublisher applicationEventPublisher;

	public PartyOverviewOutboxWriter(final PartyOverviewOutboxRepository outboxRepository, final PartyOverviewProperties properties, final ApplicationEventPublisher applicationEventPublisher) {
		this.outboxRepository = outboxRepository;
		this.properties = properties;
		this.applicationEventPublisher = applicationEventPublisher;
	}

	/**
	 * Writes the change as an activity on the outbox row of the errand, and writes the row if this is the first change to
	 * the errand in the transaction.
	 *
	 * @param change the change to the errand
	 */
	@TransactionalEventListener(phase = BEFORE_COMMIT)
	public void onErrandChanged(final ErrandChanged change) {
		if (DELETED != change.activityType() && !properties.publishes(change.namespace())) {
			return;
		}

		final var activity = new Activity()
			.withType(change.activityType().name())
			.withPerformedBy(performedBy())
			.withOccurredAt(OffsetDateTime.now(systemDefault()));

		final var rows = RowsOfTransaction.current(applicationEventPublisher);
		final var row = rows.get(change.errandId());

		if (row == null) {
			rows.put(change.errandId(), outboxRepository.save(PartyOverviewOutboxEntity.builder()
				.withObjectType(ERRAND.value())
				.withObjectId(String.valueOf(change.errandId()))
				.withMunicipalityId(change.municipalityId())
				.withActivities(List.of(activity))
				.withVersion(change.version())
				.build()));
			return;
		}

		// The row is managed, so the changes are flushed when the transaction commits. A new list, so that Hibernate sees
		// the change.
		final var activities = new ArrayList<>(row.getActivities());
		activities.add(activity);
		row.setActivities(activities);
		Optional.ofNullable(change.version()).ifPresent(row::setVersion);
	}

	static PerformedBy performedBy() {
		return Optional.ofNullable(Identifier.get())
			.filter(identifier -> AD_ACCOUNT == identifier.getType() || PARTY_ID == identifier.getType())
			.filter(identifier -> isNotBlank(identifier.getValue()))
			.map(identifier -> new PerformedBy()
				.withType(identifier.getType().name())
				.withValue(truncate(identifier.getValue(), PERFORMED_BY_VALUE_LENGTH)))
			.orElseGet(() -> new PerformedBy().withType(SYSTEM));
	}

	/**
	 * The outbox rows written in the current transaction, by errand id, kept among the synchronizations of the
	 * transaction so that they are gone with it. Sends {@link PartyOverviewOutboxCommitted} after the commit.
	 */
	static final class RowsOfTransaction implements TransactionSynchronization {

		private final Map<Long, PartyOverviewOutboxEntity> rows = new HashMap<>();
		private final ApplicationEventPublisher applicationEventPublisher;

		private RowsOfTransaction(final ApplicationEventPublisher applicationEventPublisher) {
			this.applicationEventPublisher = applicationEventPublisher;
		}

		static RowsOfTransaction current(final ApplicationEventPublisher applicationEventPublisher) {
			return TransactionSynchronizationManager.getSynchronizations().stream()
				.filter(RowsOfTransaction.class::isInstance)
				.map(RowsOfTransaction.class::cast)
				.findFirst()
				.orElseGet(() -> {
					final var rowsOfTransaction = new RowsOfTransaction(applicationEventPublisher);
					TransactionSynchronizationManager.registerSynchronization(rowsOfTransaction);
					return rowsOfTransaction;
				});
		}

		PartyOverviewOutboxEntity get(final Long errandId) {
			return rows.get(errandId);
		}

		void put(final Long errandId, final PartyOverviewOutboxEntity row) {
			rows.put(errandId, row);
		}

		@Override
		public void afterCommit() {
			applicationEventPublisher.publishEvent(new PartyOverviewOutboxCommitted());
		}
	}
}
