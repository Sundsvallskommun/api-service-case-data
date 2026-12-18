package se.sundsvall.casedata.service.partyoverview;

import generated.se.sundsvall.partyoverview.Activity;
import generated.se.sundsvall.partyoverview.PerformedBy;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionSynchronizationUtils;
import se.sundsvall.casedata.integration.db.PartyOverviewOutboxRepository;
import se.sundsvall.casedata.integration.db.model.ErrandEntity;
import se.sundsvall.casedata.integration.db.model.PartyOverviewOutboxEntity;
import se.sundsvall.casedata.integration.partyoverview.PartyOverviewProperties;
import se.sundsvall.dept44.support.Identifier;

import static java.time.OffsetDateTime.now;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PartyOverviewOutboxWriterTest {

	private static final String OPTED_IN = "SBK_MEX";
	private static final String NOT_OPTED_IN = "SBK_PARKING_PERMIT";

	@Mock
	private PartyOverviewOutboxRepository outboxRepositoryMock;

	@Mock
	private ApplicationEventPublisher applicationEventPublisherMock;

	@Captor
	private ArgumentCaptor<PartyOverviewOutboxEntity> rowCaptor;

	private PartyOverviewOutboxWriter writer;

	@BeforeEach
	void setUp() {
		final var properties = new PartyOverviewProperties(List.of(OPTED_IN), new PartyOverviewProperties.Relay(true, 500, null, null));
		writer = new PartyOverviewOutboxWriter(outboxRepositoryMock, properties, applicationEventPublisherMock);
		TransactionSynchronizationManager.initSynchronization();
	}

	@AfterEach
	void tearDown() {
		TransactionSynchronizationManager.clearSynchronization();
		Identifier.remove();
	}

	@Test
	void writesARowForAChangeInANamespaceWithOptIn() {
		Identifier.set(Identifier.parse("ad-account; type=adAccount"));
		when(outboxRepositoryMock.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
		final var before = now();

		writer.onErrandChanged(ErrandChanged.updated(errand(OPTED_IN)));

		verify(outboxRepositoryMock).save(rowCaptor.capture());
		final var row = rowCaptor.getValue();
		assertThat(row.getObjectType()).isEqualTo("ERRAND");
		assertThat(row.getObjectId()).isEqualTo("123");
		assertThat(row.getMunicipalityId()).isEqualTo("2281");
		assertThat(row.getVersion()).isNull();
		assertThat(row.getActivities()).singleElement().satisfies(activity -> {
			assertThat(activity.getType()).isEqualTo("UPDATED");
			assertThat(activity.getDescription()).isNull();
			assertThat(activity.getPerformedBy()).isEqualTo(new PerformedBy().withType("AD_ACCOUNT").withValue("ad-account"));
			assertThat(activity.getOccurredAt()).isAfterOrEqualTo(before);
		});
		verifyNoMoreInteractions(outboxRepositoryMock);
	}

	@Test
	void writesNoRowForAChangeInANamespaceWithoutOptIn() {
		writer.onErrandChanged(ErrandChanged.created(errand(NOT_OPTED_IN)));
		writer.onErrandChanged(ErrandChanged.updated(errand(NOT_OPTED_IN)));

		verifyNoInteractions(outboxRepositoryMock);
		assertThat(TransactionSynchronizationManager.getSynchronizations()).isEmpty();
	}

	@Test
	void writesARowWithTheVersionForADeletionAlsoWithoutOptIn() {
		when(outboxRepositoryMock.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

		writer.onErrandChanged(ErrandChanged.deleted(errand(NOT_OPTED_IN)));

		verify(outboxRepositoryMock).save(rowCaptor.capture());
		assertThat(rowCaptor.getValue().getVersion()).isEqualTo(5L);
		assertThat(rowCaptor.getValue().getActivities()).extracting(Activity::getType).containsExactly("DELETED");
	}

	@Test
	void writesOneRowPerErrandAndTransaction() {
		when(outboxRepositoryMock.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
		final var errand = errand(OPTED_IN);
		final var other = errand(OPTED_IN);
		other.setId(456L);

		writer.onErrandChanged(ErrandChanged.created(errand));
		writer.onErrandChanged(ErrandChanged.updated(errand));
		writer.onErrandChanged(ErrandChanged.updated(other));
		writer.onErrandChanged(ErrandChanged.deleted(errand));

		verify(outboxRepositoryMock, org.mockito.Mockito.times(2)).save(rowCaptor.capture());
		final var row = rowCaptor.getAllValues().getFirst();
		assertThat(row.getObjectId()).isEqualTo("123");
		assertThat(row.getActivities()).extracting(Activity::getType).containsExactly("CREATED", "UPDATED", "DELETED");
		assertThat(row.getVersion()).isEqualTo(5L);
		assertThat(rowCaptor.getAllValues().getLast().getObjectId()).isEqualTo("456");
		assertThat(rowCaptor.getAllValues().getLast().getActivities()).extracting(Activity::getType).containsExactly("UPDATED");
	}

	@Test
	void signalsTheRelayOnceAfterCommit() {
		when(outboxRepositoryMock.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
		final var errand = errand(OPTED_IN);
		final var other = errand(OPTED_IN);
		other.setId(456L);

		writer.onErrandChanged(ErrandChanged.created(errand));
		writer.onErrandChanged(ErrandChanged.updated(other));
		verifyNoInteractions(applicationEventPublisherMock);

		TransactionSynchronizationUtils.triggerAfterCommit();

		verify(applicationEventPublisherMock).publishEvent(new PartyOverviewOutboxCommitted());
		verifyNoMoreInteractions(applicationEventPublisherMock);
	}

	@Test
	void performedByAPartyId() {
		Identifier.set(Identifier.parse("8e2c9f0b-5a3d-4c11-9d0e-2f1b7a6c4d21; type=partyId"));

		assertThat(PartyOverviewOutboxWriter.performedBy()).isEqualTo(new PerformedBy().withType("PARTY_ID").withValue("8e2c9f0b-5a3d-4c11-9d0e-2f1b7a6c4d21"));
	}

	@Test
	void performedBySystemWithACustomIdentifier() {
		Identifier.set(Identifier.parse("some-client; type=custom"));

		assertThat(PartyOverviewOutboxWriter.performedBy()).isEqualTo(new PerformedBy().withType("SYSTEM"));
	}

	@Test
	void performedBySystemWithoutAnIdentifier() {
		assertThat(PartyOverviewOutboxWriter.performedBy()).isEqualTo(new PerformedBy().withType("SYSTEM"));
	}

	private static ErrandEntity errand(final String namespace) {
		return ErrandEntity.builder()
			.withId(123L)
			.withVersion(5)
			.withMunicipalityId("2281")
			.withNamespace(namespace)
			.build();
	}
}
