package se.sundsvall.casedata.service.scheduler.partyoverview;

import generated.se.sundsvall.partyoverview.Activity;
import generated.se.sundsvall.partyoverview.ObjectMessage;
import java.net.ConnectException;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.amqp.AmqpConnectException;
import org.springframework.data.domain.Limit;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.SimpleTransactionStatus;
import se.sundsvall.casedata.integration.db.CaseTypeRepository;
import se.sundsvall.casedata.integration.db.ErrandRepository;
import se.sundsvall.casedata.integration.db.PartyOverviewOutboxRepository;
import se.sundsvall.casedata.integration.db.PartyOverviewOutboxRepository.WaitingRow;
import se.sundsvall.casedata.integration.db.model.CaseTypeEntity;
import se.sundsvall.casedata.integration.db.model.ErrandEntity;
import se.sundsvall.casedata.integration.db.model.PartyOverviewOutboxEntity;
import se.sundsvall.casedata.integration.partyoverview.PartyOverviewProperties;
import se.sundsvall.dept44.rabbitmq.Dept44RabbitPublisher;
import se.sundsvall.dept44.rabbitmq.OutgoingMessage;

import static generated.se.sundsvall.partyoverview.Operation.DELETE;
import static generated.se.sundsvall.partyoverview.Operation.UPDATE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PartyOverviewOutboxPublisherTest {

	private static final OffsetDateTime CREATED = OffsetDateTime.parse("2026-11-18T08:00:00+01:00");
	private static final OffsetDateTime UPDATED = OffsetDateTime.parse("2026-11-20T10:15:00+01:00");
	private static final String OPTED_IN = "SBK_MEX";

	@Mock
	private PartyOverviewOutboxRepository outboxRepositoryMock;

	@Mock
	private ErrandRepository errandRepositoryMock;

	@Mock
	private CaseTypeRepository caseTypeRepositoryMock;

	@Mock
	private Dept44RabbitPublisher publisherMock;

	@Mock
	private PlatformTransactionManager transactionManagerMock;

	@Captor
	private ArgumentCaptor<OutgoingMessage> messageCaptor;

	@Captor
	private ArgumentCaptor<TransactionDefinition> transactionCaptor;

	private PartyOverviewOutboxPublisher outboxPublisher;

	@BeforeEach
	void setUp() {
		outboxPublisher = outboxPublisher(500, Duration.ofMinutes(4));
	}

	private PartyOverviewOutboxPublisher outboxPublisher(final int batchSize, final Duration maximumRunTime) {
		final var properties = new PartyOverviewProperties(Set.of(OPTED_IN), new PartyOverviewProperties.OutboxPublisher(batchSize, maximumRunTime, Duration.ofMinutes(15)));
		return new PartyOverviewOutboxPublisher(outboxRepositoryMock, errandRepositoryMock, caseTypeRepositoryMock, publisherMock, properties, transactionManagerMock, "0 */1 * * * *");
	}

	@Test
	void publishesAnUpdateWithTheActivitiesOfAllRows() {
		final var rows = List.of(row(1L, "123", null, "CREATED"), row(2L, "123", null, "UPDATED"));
		final var errand = errand(OPTED_IN);
		when(transactionManagerMock.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
		when(outboxRepositoryMock.findByObjectTypeAndIdGreaterThanOrderByIdAsc("ERRAND", 0L, Limit.of(500))).thenReturn(waiting(rows));
		when(outboxRepositoryMock.findByObjectTypeAndObjectIdOrderByIdAsc("ERRAND", "123")).thenReturn(rows);
		when(errandRepositoryMock.findById(123L)).thenReturn(Optional.of(errand));
		when(caseTypeRepositoryMock.findByMunicipalityIdAndNamespaceAndType("2281", OPTED_IN, "LEASE_REQUEST"))
			.thenReturn(Optional.of(CaseTypeEntity.builder().withDisplayName("Markupplåtelse").build()));

		outboxPublisher.publishWaiting();

		final var inOrder = inOrder(transactionManagerMock, errandRepositoryMock, outboxRepositoryMock, publisherMock);
		inOrder.verify(transactionManagerMock).getTransaction(transactionCaptor.capture());
		inOrder.verify(errandRepositoryMock).lockSharedById(123L);
		inOrder.verify(outboxRepositoryMock).findByObjectTypeAndObjectIdOrderByIdAsc("ERRAND", "123");
		inOrder.verify(errandRepositoryMock).findById(123L);
		inOrder.verify(publisherMock).publish(messageCaptor.capture());
		inOrder.verify(outboxRepositoryMock).deleteAllByIdInBatch(List.of(1L, 2L));
		inOrder.verify(transactionManagerMock).commit(any());
		// The next batch starts after the last row of this one
		verify(outboxRepositoryMock).findByObjectTypeAndIdGreaterThanOrderByIdAsc("ERRAND", 2L, Limit.of(500));

		assertThat(transactionCaptor.getValue().getIsolationLevel()).isEqualTo(TransactionDefinition.ISOLATION_READ_COMMITTED);

		final var outgoing = messageCaptor.getValue();
		assertThat(outgoing.getExchange()).isEqualTo("api-fabriken.crm-object");
		assertThat(outgoing.getRoutingKey()).isEqualTo("errand.update");
		assertThat(UUID.fromString(outgoing.getMessageId())).isNotNull();
		assertThat(outgoing.getHeaders()).containsExactlyInAnyOrderEntriesOf(Map.of(
			"cloudEvents:specversion", "1.0",
			"cloudEvents:id", outgoing.getMessageId(),
			"cloudEvents:source", "CASE_DATA",
			"cloudEvents:type", "errand.update",
			"cloudEvents:subject", "123",
			"cloudEvents:time", "2026-11-20T10:15:00+01:00"));

		final var message = (ObjectMessage) outgoing.getPayload();
		assertThat(message.getOperation()).isEqualTo(UPDATE);
		assertThat(message.getVersion()).isEqualTo(7L);
		assertThat(message.getObject().getTitle()).isEqualTo("Markupplåtelse Storgatan");
		assertThat(message.getActivities()).extracting(Activity::getType).containsExactly("CREATED", "UPDATED");
		assertThat(message.getParties()).isEmpty();
	}

	@Test
	void publishesAConfidentialErrandAsDelete() {
		final var rows = List.of(row(1L, "123", null, "UPDATED"));
		final var errand = errand(OPTED_IN);
		errand.setConfidential(true);
		mockOneErrand(rows, Optional.of(errand));

		outboxPublisher.publishWaiting();

		verify(publisherMock).publish(messageCaptor.capture());
		final var message = (ObjectMessage) messageCaptor.getValue().getPayload();
		assertThat(messageCaptor.getValue().getRoutingKey()).isEqualTo("errand.delete");
		assertThat(message.getOperation()).isEqualTo(DELETE);
		assertThat(message.getVersion()).isEqualTo(7L);
		assertThat(message.getParties()).isNull();
		assertThat(message.getObject()).isNull();
		verify(outboxRepositoryMock).deleteAllByIdInBatch(List.of(1L));
		verifyNoInteractions(caseTypeRepositoryMock);
	}

	@Test
	void publishesAnErrandInANamespaceWithoutOptInAsDelete() {
		final var rows = List.of(row(1L, "123", null));
		mockOneErrand(rows, Optional.of(errand("SBK_PARKING_PERMIT")));

		outboxPublisher.publishWaiting();

		verify(publisherMock).publish(messageCaptor.capture());
		assertThat(((ObjectMessage) messageCaptor.getValue().getPayload()).getOperation()).isEqualTo(DELETE);
		assertThat(((ObjectMessage) messageCaptor.getValue().getPayload()).getActivities()).isEmpty();
		verify(outboxRepositoryMock).deleteAllByIdInBatch(List.of(1L));
	}

	@Test
	void publishesADeletedErrandAsDeleteWithTheVersionOfItsRow() {
		final var rows = List.of(row(1L, "123", null, "UPDATED"), row(2L, "123", 8L, "DELETED"));
		mockOneErrand(rows, Optional.empty());

		outboxPublisher.publishWaiting();

		verify(publisherMock).publish(messageCaptor.capture());
		final var outgoing = messageCaptor.getValue();
		final var message = (ObjectMessage) outgoing.getPayload();
		assertThat(outgoing.getRoutingKey()).isEqualTo("errand.delete");
		assertThat(outgoing.getHeaders()).doesNotContainKey("cloudEvents:time").containsEntry("cloudEvents:subject", "123");
		assertThat(message.getOperation()).isEqualTo(DELETE);
		assertThat(message.getObjectId()).isEqualTo("123");
		assertThat(message.getMunicipalityId()).isEqualTo("2281");
		assertThat(message.getVersion()).isEqualTo(8L);
		assertThat(message.getActivities()).extracting(Activity::getType).containsExactly("UPDATED", "DELETED");
		verify(outboxRepositoryMock).deleteAllByIdInBatch(List.of(1L, 2L));
	}

	@Test
	void removesTheRowsOfADeletedErrandWithoutVersionWithoutPublishing() {
		final var rows = List.of(row(1L, "123", null));
		mockOneErrand(rows, Optional.empty());

		outboxPublisher.publishWaiting();

		verify(outboxRepositoryMock).deleteAllByIdInBatch(List.of(1L));
		verifyNoInteractions(publisherMock);
	}

	@Test
	void doesNothingWhenAnotherRunHasPublishedTheRows() {
		when(transactionManagerMock.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
		when(outboxRepositoryMock.findByObjectTypeAndIdGreaterThanOrderByIdAsc("ERRAND", 0L, Limit.of(500))).thenReturn(waiting(row(1L, "123", null)));
		when(outboxRepositoryMock.findByObjectTypeAndObjectIdOrderByIdAsc("ERRAND", "123")).thenReturn(List.of());

		outboxPublisher.publishWaiting();

		verify(errandRepositoryMock).lockSharedById(123L);
		verify(errandRepositoryMock, never()).findById(any());
		verify(outboxRepositoryMock, never()).deleteAllByIdInBatch(any());
		verifyNoInteractions(publisherMock);
	}

	@Test
	void aFailedPublishEndsTheRunAndPausesTheRunsAfterCommit() {
		final var status = new SimpleTransactionStatus();
		when(transactionManagerMock.getTransaction(any())).thenReturn(status);
		when(outboxRepositoryMock.findByObjectTypeAndIdGreaterThanOrderByIdAsc("ERRAND", 0L, Limit.of(500))).thenReturn(waiting(row(1L, "123", null), row(2L, "456", null)));
		when(outboxRepositoryMock.findByObjectTypeAndObjectIdOrderByIdAsc("ERRAND", "123")).thenReturn(List.of(row(1L, "123", null)));
		when(errandRepositoryMock.findById(123L)).thenReturn(Optional.of(errand(OPTED_IN)));
		doThrow(new AmqpConnectException(new ConnectException("Connection refused"))).when(publisherMock).publish(any());
		assertThat(outboxPublisher.isPaused()).isFalse();

		outboxPublisher.publishWaiting();

		verify(publisherMock).publish(any());
		verify(transactionManagerMock).rollback(status);
		verify(outboxRepositoryMock, never()).deleteAllByIdInBatch(any());
		verify(outboxRepositoryMock, never()).findByObjectTypeAndObjectIdOrderByIdAsc("ERRAND", "456");
		verify(outboxRepositoryMock).findByObjectTypeAndIdGreaterThanOrderByIdAsc(any(), any(), any());
		assertThat(outboxPublisher.isPaused()).isTrue();
	}

	@Test
	void anotherFailureLeavesTheRowsOfThatErrandAndGoesOn() {
		when(transactionManagerMock.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
		final var failing = row(1L, "123", null);
		final var other = row(2L, "456", null);
		when(outboxRepositoryMock.findByObjectTypeAndIdGreaterThanOrderByIdAsc("ERRAND", 0L, Limit.of(500))).thenReturn(waiting(failing, other));
		// A later row of the failed errand
		when(outboxRepositoryMock.findByObjectTypeAndIdGreaterThanOrderByIdAsc("ERRAND", 2L, Limit.of(500))).thenReturn(waiting(row(3L, "123", null)));
		when(outboxRepositoryMock.findByObjectTypeAndObjectIdOrderByIdAsc("ERRAND", "123")).thenReturn(List.of(failing));
		when(outboxRepositoryMock.findByObjectTypeAndObjectIdOrderByIdAsc("ERRAND", "456")).thenReturn(List.of(other));
		when(errandRepositoryMock.findById(123L)).thenThrow(new IllegalStateException("Broken errand"));
		when(errandRepositoryMock.findById(456L)).thenReturn(Optional.empty());

		outboxPublisher.publishWaiting();

		verify(outboxRepositoryMock).deleteAllByIdInBatch(List.of(2L));
		verify(outboxRepositoryMock, never()).deleteAllByIdInBatch(List.of(1L));
		// The second batch holds only the failed errand, which is not tried again in the run
		verify(outboxRepositoryMock, times(3)).findByObjectTypeAndIdGreaterThanOrderByIdAsc(any(), any(), any());
		verify(outboxRepositoryMock).findByObjectTypeAndIdGreaterThanOrderByIdAsc("ERRAND", 3L, Limit.of(500));
		verify(outboxRepositoryMock, times(1)).findByObjectTypeAndObjectIdOrderByIdAsc("ERRAND", "123");
		assertThat(outboxPublisher.isPaused()).isFalse();
	}

	@Test
	void failedErrandsThatHaveAWholeBatchDoNotHoldBackTheOthers() {
		when(transactionManagerMock.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
		final var failing = List.of(row(1L, "123", null), row(2L, "123", null));
		final var other = row(3L, "456", null);
		when(outboxRepositoryMock.findByObjectTypeAndIdGreaterThanOrderByIdAsc("ERRAND", 0L, Limit.of(2))).thenReturn(waiting(failing));
		when(outboxRepositoryMock.findByObjectTypeAndIdGreaterThanOrderByIdAsc("ERRAND", 2L, Limit.of(2))).thenReturn(waiting(other));
		when(outboxRepositoryMock.findByObjectTypeAndObjectIdOrderByIdAsc("ERRAND", "123")).thenReturn(failing);
		when(outboxRepositoryMock.findByObjectTypeAndObjectIdOrderByIdAsc("ERRAND", "456")).thenReturn(List.of(other));
		when(errandRepositoryMock.findById(123L)).thenThrow(new IllegalStateException("Broken errand"));
		when(errandRepositoryMock.findById(456L)).thenReturn(Optional.empty());

		outboxPublisher(2, Duration.ofMinutes(4)).publishWaiting();

		verify(outboxRepositoryMock).deleteAllByIdInBatch(List.of(3L));
		verify(outboxRepositoryMock, never()).deleteAllByIdInBatch(List.of(1L, 2L));
		verify(outboxRepositoryMock).findByObjectTypeAndIdGreaterThanOrderByIdAsc("ERRAND", 3L, Limit.of(2));
	}

	@Test
	void publishesAnErrandWithoutCaseTypeWithTheTitleAdditionAsTitle() {
		final var rows = List.of(row(1L, "123", null, "UPDATED"));
		final var errand = errand(OPTED_IN);
		errand.setCaseType(null);
		mockOneErrand(rows, Optional.of(errand));

		outboxPublisher.publishWaiting();

		verify(publisherMock).publish(messageCaptor.capture());
		final var message = (ObjectMessage) messageCaptor.getValue().getPayload();
		assertThat(message.getObject().getTitle()).isEqualTo("Storgatan");
		assertThat(message.getObject().getCategory()).isNull();
		verifyNoInteractions(caseTypeRepositoryMock);
	}

	@Test
	void stopsAtTheMaximumRunTime() {
		outboxPublisher(500, Duration.ZERO).publishWaiting();

		verifyNoInteractions(outboxRepositoryMock, errandRepositoryMock, publisherMock, transactionManagerMock);
	}

	@Test
	void stopsWhenItsThreadIsInterrupted() {
		Thread.currentThread().interrupt();
		try {
			outboxPublisher.publishWaiting();
		} finally {
			// Clears the flag, so that it does not reach the next test
			assertThat(Thread.interrupted()).isTrue();
		}

		verifyNoInteractions(outboxRepositoryMock, errandRepositoryMock, publisherMock, transactionManagerMock);
	}

	private void mockOneErrand(final List<PartyOverviewOutboxEntity> rows, final Optional<ErrandEntity> errand) {
		when(transactionManagerMock.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
		when(outboxRepositoryMock.findByObjectTypeAndIdGreaterThanOrderByIdAsc("ERRAND", 0L, Limit.of(500))).thenReturn(waiting(rows));
		when(outboxRepositoryMock.findByObjectTypeAndObjectIdOrderByIdAsc("ERRAND", "123")).thenReturn(rows);
		when(errandRepositoryMock.findById(123L)).thenReturn(errand);
	}

	private static List<WaitingRow> waiting(final List<PartyOverviewOutboxEntity> rows) {
		return rows.stream().map(row -> new WaitingRow(row.getId(), row.getObjectId())).toList();
	}

	private static List<WaitingRow> waiting(final PartyOverviewOutboxEntity... rows) {
		return waiting(List.of(rows));
	}

	private static PartyOverviewOutboxEntity row(final Long id, final String errandId, final Long version, final String... activityTypes) {
		return PartyOverviewOutboxEntity.builder()
			.withId(id)
			.withObjectType("ERRAND")
			.withObjectId(errandId)
			.withMunicipalityId("2281")
			.withVersion(version)
			.withActivities(Arrays.stream(activityTypes).map(type -> new Activity().withType(type).withOccurredAt(UPDATED)).toList())
			.build();
	}

	private static ErrandEntity errand(final String namespace) {
		return ErrandEntity.builder()
			.withId(123L)
			.withVersion(7)
			.withErrandNumber("MEX-2026-000001")
			.withMunicipalityId("2281")
			.withNamespace(namespace)
			.withCaseType("LEASE_REQUEST")
			.withCaseTitleAddition("Storgatan")
			.withCreated(CREATED)
			.withUpdated(UPDATED)
			.withStakeholders(new ArrayList<>())
			.build();
	}
}
