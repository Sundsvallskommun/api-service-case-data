package se.sundsvall.casedata.service.scheduler.partyoverview;

import generated.se.sundsvall.partyoverview.Activity;
import generated.se.sundsvall.partyoverview.ObjectMessage;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.AmqpException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.domain.Limit;
import org.springframework.scheduling.support.CronExpression;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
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

import static generated.se.sundsvall.partyoverview.ObjectType.ERRAND;
import static java.time.ZoneId.systemDefault;
import static java.time.format.DateTimeFormatter.ISO_OFFSET_DATE_TIME;
import static java.util.function.Predicate.not;
import static org.springframework.transaction.TransactionDefinition.ISOLATION_READ_COMMITTED;
import static se.sundsvall.casedata.service.util.mappers.PartyOverviewMapper.toDeleteMessage;
import static se.sundsvall.casedata.service.util.mappers.PartyOverviewMapper.toRoutingKey;
import static se.sundsvall.casedata.service.util.mappers.PartyOverviewMapper.toUpdateMessage;
import static se.sundsvall.dept44.util.LogUtils.sanitizeForLogging;

/**
 * Publishes the errands in the party-overview outbox on the exchange {@code api-fabriken.crm-object}. It is
 * the relay of the outbox pattern, and {@code PartyOverviewOutboxWriter} writes the rows it publishes.
 * <p>
 * A run picks the errands from the oldest rows, in the order they were written, and publishes one message per errand
 * with the activities of all its rows. Each errand is published in a transaction of its own with READ COMMITTED, whose
 * first statement is a shared lock on the row of the errand. The lock makes the rows and the state of the errand belong
 * together, and is held until the broker has confirmed the message, so that a change to the errand waits meanwhile.
 * The rows are removed by id once the broker has confirmed the message.
 * <p>
 * An errand that is confidential, or whose namespace has no opt-in, is published as {@code DELETE}. So is an errand
 * that is gone, with the version saved on its rows when it was deleted. A gone errand none of whose rows has a version
 * has already been published as {@code DELETE}, and its rows are removed without publishing.
 * <p>
 * An {@link AmqpException} from the publishing ends the run, the rows are left for the next one, and the runs after
 * commit are paused for one schedule interval, so that only the scheduled run tries again. Any other failure leaves
 * the rows of that errand, which hold back its later rows, and the run goes on with the next errand. The scheduled run
 * and the runs after commit take the same lock, so that only one relay runs at a time. Nothing here logs an errand or
 * a message.
 */
@Component
@ConditionalOnProperty(name = "dept44.rabbitmq.enabled", havingValue = "true")
public class PartyOverviewOutboxPublisher {

	private static final String EXCHANGE = "api-fabriken.crm-object";
	private static final String SOURCE = "CASE_DATA";
	private static final String SPEC_VERSION = "1.0";
	private static final String HEADER_SPECVERSION = "cloudEvents:specversion";
	private static final String HEADER_ID = "cloudEvents:id";
	private static final String HEADER_SOURCE = "cloudEvents:source";
	private static final String HEADER_TYPE = "cloudEvents:type";
	private static final String HEADER_SUBJECT = "cloudEvents:subject";
	private static final String HEADER_TIME = "cloudEvents:time";

	private static final Logger LOG = LoggerFactory.getLogger(PartyOverviewOutboxPublisher.class);

	private final PartyOverviewOutboxRepository outboxRepository;
	private final ErrandRepository errandRepository;
	private final CaseTypeRepository caseTypeRepository;
	private final Dept44RabbitPublisher publisher;
	private final PartyOverviewProperties properties;
	private final TransactionTemplate transactionTemplate;
	private final CronExpression schedule;

	private volatile Instant pausedUntil = Instant.MIN;

	public PartyOverviewOutboxPublisher(
		final PartyOverviewOutboxRepository outboxRepository,
		final ErrandRepository errandRepository,
		final CaseTypeRepository caseTypeRepository,
		final Dept44RabbitPublisher publisher,
		final PartyOverviewProperties properties,
		final PlatformTransactionManager transactionManager,
		@Value("${scheduler.party-overview-outbox-publisher.cron}") final String cron) {

		this.outboxRepository = outboxRepository;
		this.errandRepository = errandRepository;
		this.caseTypeRepository = caseTypeRepository;
		this.publisher = publisher;
		this.properties = properties;
		this.transactionTemplate = new TransactionTemplate(transactionManager);
		this.transactionTemplate.setIsolationLevel(ISOLATION_READ_COMMITTED);
		this.schedule = CronExpression.parse(cron);
	}

	/**
	 * Publishes what is waiting in the outbox, until it is empty, the run has gone on for the maximum run time or its
	 * thread is interrupted. Called with the lock held.
	 * <p>
	 * Each batch is read after the last row of the one before, so that errands that failed hold back only their own later
	 * rows, however many of the oldest rows they have.
	 */
	public void publishWaiting() {
		final var deadline = Instant.now().plus(properties.outboxPublisher().maximumRunTime());
		final Set<String> failed = new HashSet<>();
		var lastRowId = 0L;

		while (isRunning(deadline)) {
			// Read outside the transactions, so that every errand is locked as the first statement of its own
			final var rows = outboxRepository.findByObjectTypeAndIdGreaterThanOrderByIdAsc(ERRAND.value(), lastRowId, Limit.of(properties.outboxPublisher().batchSize()));
			if (rows.isEmpty()) {
				return;
			}
			lastRowId = rows.getLast().id();

			final var errandIds = rows.stream()
				.map(WaitingRow::objectId)
				.filter(not(failed::contains))
				.distinct()
				.toList();

			for (final var errandId : errandIds) {
				if (!isRunning(deadline) || !publishErrandOrFail(errandId, failed)) {
					return;
				}
			}
		}
	}

	/**
	 * Whether the runs after commit are paused, since a run has ended on a failed publish within the last schedule
	 * interval.
	 */
	public boolean isPaused() {
		return Instant.now().isBefore(pausedUntil);
	}

	/**
	 * Whether the run goes on: it has not reached its maximum run time, and its thread has not been interrupted, as it is
	 * when the pod stops.
	 */
	private static boolean isRunning(final Instant deadline) {
		return Instant.now().isBefore(deadline) && !Thread.currentThread().isInterrupted();
	}

	/**
	 * Publishes one errand. Returns false when the run is to end.
	 */
	private boolean publishErrandOrFail(final String errandId, final Set<String> failed) {
		try {
			transactionTemplate.executeWithoutResult(_ -> publishErrand(errandId));
			return true;
		} catch (final AmqpException e) {
			pause();
			LOG.warn("Publishing errand {} to party-overview failed, so the run ends and the rows wait for the scheduled run: {}", sanitizeForLogging(errandId), sanitizeForLogging(e.getMessage()));
			return false;
		} catch (final RuntimeException e) {
			failed.add(errandId);
			LOG.error("Publishing errand {} to party-overview failed, and its rows wait for the next run", sanitizeForLogging(errandId), e);
			return true;
		}
	}

	private void publishErrand(final String errandId) {
		final var id = Long.valueOf(errandId);
		errandRepository.lockSharedById(id);

		final var rows = outboxRepository.findByObjectTypeAndObjectIdOrderByIdAsc(ERRAND.value(), errandId);
		if (rows.isEmpty()) {
			// Published by another run while this one waited for the lock
			return;
		}

		final var activities = rows.stream()
			.flatMap(row -> Optional.ofNullable(row.getActivities()).orElse(List.of()).stream())
			.toList();

		errandRepository.findById(id)
			.map(errand -> toMessage(errand, activities))
			.or(() -> toDeletedMessage(errandId, rows, activities))
			.ifPresent(this::publish);

		outboxRepository.deleteAllByIdInBatch(rows.stream().map(PartyOverviewOutboxEntity::getId).toList());
	}

	private ObjectMessage toMessage(final ErrandEntity errand, final List<Activity> activities) {
		if (errand.isConfidential() || !properties.publishes(errand.getNamespace())) {
			return toDeleteMessage(errand, activities);
		}

		// An errand without a case type would otherwise get a case type whose type is missing too
		final var displayName = Optional.ofNullable(errand.getCaseType())
			.flatMap(caseType -> caseTypeRepository.findByMunicipalityIdAndNamespaceAndType(errand.getMunicipalityId(), errand.getNamespace(), caseType))
			.map(CaseTypeEntity::getDisplayName)
			.orElse(null);

		return toUpdateMessage(errand, displayName, activities);
	}

	/**
	 * The {@code DELETE} of an errand that is gone, with the version saved when it was deleted. Empty when no row has a
	 * version, since the errand has then already been published as {@code DELETE}.
	 */
	private static Optional<ObjectMessage> toDeletedMessage(final String errandId, final List<PartyOverviewOutboxEntity> rows, final List<Activity> activities) {
		return rows.stream()
			.filter(row -> Objects.nonNull(row.getVersion()))
			.max(Comparator.comparing(PartyOverviewOutboxEntity::getVersion))
			.map(row -> toDeleteMessage(errandId, row.getMunicipalityId(), row.getVersion(), activities));
	}

	private void publish(final ObjectMessage message) {
		final var messageId = UUID.randomUUID().toString();
		final var routingKey = toRoutingKey(message);

		var outgoing = OutgoingMessage.to(EXCHANGE, routingKey)
			.withPayload(message)
			.withMessageId(messageId)
			.withHeader(HEADER_SPECVERSION, SPEC_VERSION)
			.withHeader(HEADER_ID, messageId)
			.withHeader(HEADER_SOURCE, SOURCE)
			.withHeader(HEADER_TYPE, routingKey)
			.withHeader(HEADER_SUBJECT, message.getObjectId());

		if (message.getSourceModified() != null) {
			outgoing = outgoing.withHeader(HEADER_TIME, ISO_OFFSET_DATE_TIME.format(message.getSourceModified()));
		}

		publisher.publish(outgoing);
	}

	/**
	 * Pauses the runs after commit for one schedule interval.
	 */
	private void pause() {
		final var now = ZonedDateTime.now(systemDefault());
		final var interval = Optional.ofNullable(schedule.next(now))
			.map(next -> Duration.between(next, Objects.requireNonNullElse(schedule.next(next), next)))
			.orElse(Duration.ZERO);
		pausedUntil = now.toInstant().plus(interval);
	}
}
