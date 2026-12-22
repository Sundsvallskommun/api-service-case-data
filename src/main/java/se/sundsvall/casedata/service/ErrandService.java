package se.sundsvall.casedata.service;

import generated.se.sundsvall.relation.Relation;
import generated.se.sundsvall.relation.ResourceIdentifier;
import java.util.List;
import java.util.Optional;
import org.hibernate.query.sqm.PathElementException;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.InvalidDataAccessApiUsageException;
import org.springframework.data.core.PropertyReferenceException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import se.sundsvall.casedata.api.model.Errand;
import se.sundsvall.casedata.api.model.Notification;
import se.sundsvall.casedata.api.model.PatchErrand;
import se.sundsvall.casedata.integration.db.AttachmentRepository;
import se.sundsvall.casedata.integration.db.ErrandRepository;
import se.sundsvall.casedata.integration.db.model.ErrandEntity;
import se.sundsvall.casedata.integration.eventlog.EventlogIntegration;
import se.sundsvall.casedata.integration.relation.RelationClient;
import se.sundsvall.casedata.service.partyoverview.ErrandChanged;
import se.sundsvall.casedata.service.util.mappers.EntityMapper;
import se.sundsvall.casedata.service.util.mappers.PatchMapper;
import se.sundsvall.dept44.problem.Problem;

import static java.time.OffsetDateTime.now;
import static java.time.ZoneId.systemDefault;
import static java.util.Collections.emptyList;
import static java.util.Objects.isNull;
import static org.apache.commons.lang3.StringUtils.isNotBlank;
import static org.springframework.http.HttpStatus.BAD_REQUEST;
import static org.springframework.http.HttpStatus.NOT_FOUND;
import static se.sundsvall.casedata.integration.db.model.enums.NotificationSubType.ERRAND;
import static se.sundsvall.casedata.integration.db.model.enums.NotificationSubType.SYSTEM;
import static se.sundsvall.casedata.integration.db.specification.ErrandEntitySpecification.buildMunicipalityIdFilter;
import static se.sundsvall.casedata.integration.db.specification.ErrandEntitySpecification.buildNamespaceFilter;
import static se.sundsvall.casedata.integration.db.specification.ErrandEntitySpecification.distinct;
import static se.sundsvall.casedata.service.model.EventType.UPDATE;
import static se.sundsvall.casedata.service.util.Constants.CAMUNDA_USERS;
import static se.sundsvall.casedata.service.util.Constants.ERRAND_ENTITY_NOT_FOUND;
import static se.sundsvall.casedata.service.util.Constants.NOTIFICATION_ERRAND_UPDATED;
import static se.sundsvall.casedata.service.util.ServiceUtil.getAdUser;
import static se.sundsvall.casedata.service.util.mappers.EntityMapper.toErrand;
import static se.sundsvall.casedata.service.util.mappers.EntityMapper.toErrandEntity;
import static se.sundsvall.casedata.service.util.mappers.EntityMapper.toOwnerId;

@Service
@Transactional
public class ErrandService {

	private static final String REFERRED_FROM_RESOURCE_IDENTIFIER_TYPE = "case";
	private static final String REFERRED_FROM_RESOURCE_IDENTIFIER_SERVICE = "casedata";

	private final ErrandRepository errandRepository;
	private final AttachmentRepository attachmentRepository;
	private final ProcessService processService;
	private final NotificationService notificationService;
	private final ApplicationEventPublisher applicationEventPublisher;
	private final EventlogIntegration eventlogIntegration;
	private final RelationClient relationClient;

	public ErrandService(final ErrandRepository errandRepository,
		final AttachmentRepository attachmentRepository,
		final ProcessService processService,
		final NotificationService notificationService,
		final ApplicationEventPublisher applicationEventPublisher,
		final EventlogIntegration eventlogIntegration,
		final RelationClient relationClient) {
		this.errandRepository = errandRepository;
		this.attachmentRepository = attachmentRepository;
		this.processService = processService;
		this.notificationService = notificationService;
		this.applicationEventPublisher = applicationEventPublisher;
		this.eventlogIntegration = eventlogIntegration;
		this.relationClient = relationClient;
	}

	private String determineSubType(final ErrandEntity updatedErrand) {
		var subtype = ERRAND;
		if (CAMUNDA_USERS.contains(Optional.ofNullable(updatedErrand.getUpdatedByClient()).orElse(""))) {
			subtype = SYSTEM;
		}
		return subtype.toString();
	}

	public Errand findByIdAndMunicipalityIdAndNamespace(final Long errandId, final String municipalityId, final String namespace) {
		final var errandEntity = errandRepository.findByIdAndMunicipalityIdAndNamespace(errandId, municipalityId, namespace)
			.orElseThrow(() -> Problem.valueOf(NOT_FOUND, ERRAND_ENTITY_NOT_FOUND.formatted(errandId, namespace, municipalityId)));
		return toErrand(errandEntity);
	}

	public Page<Errand> findAll(final Specification<ErrandEntity> specification, final String municipalityId, final String namespace, final Pageable pageable) {
		try {
			final var spec = buildMunicipalityIdFilter(municipalityId)
				.and(buildNamespaceFilter(namespace))
				.and(distinct());

			return errandRepository.findAll(specification != null ? spec.and(specification) : spec, pageable)
				.map(EntityMapper::toErrand);
		} catch (final PropertyReferenceException | PathElementException | InvalidDataAccessApiUsageException e) {
			throw Problem.valueOf(BAD_REQUEST, "Invalid filter parameter: " + e.getMessage());
		}
	}

	/**
	 * Saves an errand and update the process in ParkingPermit if it's a parking permit errand
	 */
	public Errand create(final Errand errand, final String municipalityId, final String namespace, final String referredFrom) {

		final var statuses = Optional.ofNullable(errand.getStatus())
			.map(List::of)
			.orElse(emptyList());

		errand.setStatuses(statuses);

		final var errandEntity = toErrandEntity(errand, municipalityId, namespace);
		final var resultErrand = errandRepository.save(errandEntity);

		if (isNotBlank(referredFrom)) {
			createRelation(municipalityId, namespace, resultErrand.getId(), referredFrom);
		}
		// Will not start a process if it's not a parking permit or mex errand
		startProcess(resultErrand);
		applicationEventPublisher.publishEvent(ErrandChanged.created(resultErrand));

		return toErrand(resultErrand);
	}

	public void update(final Long errandId, final String municipalityId, final String namespace, final PatchErrand patchErrand) {
		final var oldErrand = findErrandEntity(errandId, municipalityId, namespace);
		final var updatedErrand = errandRepository.saveAndFlush(PatchMapper.patchErrand(oldErrand, patchErrand));

		applicationEventPublisher.publishEvent(updatedErrand);
		// Sets updated, so that the version and sourceModified change also when the patch changes nothing on the errand
		// itself. After the flush, so that it goes into the UPDATE that NotificationListener causes at commit, when it sets
		// updated on the errand of the notification created below
		updatedErrand.setUpdated(now(systemDefault()));
		applicationEventPublisher.publishEvent(ErrandChanged.updated(updatedErrand));

		if (patchErrand.getStatus() != null && updatedErrand.getExternalCaseId() != null) {
			eventlogIntegration.sendEventlogEvent(municipalityId, updatedErrand, patchErrand.getStatus());
		}

		// Create notification
		notificationService.create(municipalityId, namespace, Notification.builder()
			.withCreatedBy(getAdUser())
			.withDescription(NOTIFICATION_ERRAND_UPDATED)
			.withErrandId(updatedErrand.getId())
			.withType(UPDATE.toString())
			.withSubType(determineSubType(updatedErrand))
			.withOwnerId(toOwnerId(updatedErrand))
			.build(), updatedErrand);
	}

	public void delete(final Long errandId, final String municipalityId, final String namespace) {
		final var errandEntity = findErrandEntity(errandId, municipalityId, namespace);

		// The errand's own attachments are linked by a plain errand_id column, with neither a foreign key nor a mapped
		// relation on the errand, so they are not removed along with it and would be left behind as rows no endpoint can
		// reach. Deleting them one by one rather than with a bulk query keeps them in the JaVers history. Attachments
		// belonging to the errand's decisions are handled by the cascade from the decision itself.
		attachmentRepository.deleteAll(attachmentRepository.findAllByErrandIdAndMunicipalityIdAndNamespace(errandId, municipalityId, namespace));

		errandRepository.delete(errandEntity);
		applicationEventPublisher.publishEvent(ErrandChanged.deleted(errandEntity));
	}

	private ErrandEntity findErrandEntity(final Long errandId, final String municipalityId, final String namespace) {
		return errandRepository.findWithPessimisticLockingByIdAndMunicipalityIdAndNamespace(errandId, municipalityId, namespace)
			.orElseThrow(() -> Problem.valueOf(NOT_FOUND, ERRAND_ENTITY_NOT_FOUND.formatted(errandId, namespace, municipalityId)));
	}

	private void startProcess(final ErrandEntity errand) {
		try {
			final var startProcessId = processService.startProcess(errand);
			if (!isNull(startProcessId)) {
				errand.setProcessId(startProcessId);
				errandRepository.save(errand);
			}

		} catch (final Exception e) {
			errandRepository.delete(errand);
			throw e;
		}
	}

	private void createRelation(final String municipalityId, final String namespace, final Long errandId, final String referredFrom) {
		final var parsedRelation = se.sundsvall.dept44.support.Relation.parseRelation(referredFrom);

		if (isNull(parsedRelation)) {
			throw Problem.valueOf(BAD_REQUEST, "Invalid format for referred_from parameter. Expected format: '{relationType}|{sourceResourceId};{sourceType};{sourceService};{sourceNamespace}|'");
		}

		final var relation = new Relation()
			.type(parsedRelation.getType())
			.source(new ResourceIdentifier()
				.resourceId(parsedRelation.getSource().getResourceId())
				.type(parsedRelation.getSource().getType())
				.service(parsedRelation.getSource().getService())
				.namespace(parsedRelation.getSource().getNamespace()))
			.target(new ResourceIdentifier()
				.resourceId(errandId.toString())
				.type(REFERRED_FROM_RESOURCE_IDENTIFIER_TYPE)
				.service(REFERRED_FROM_RESOURCE_IDENTIFIER_SERVICE)
				.namespace(namespace));

		relationClient.createRelation(municipalityId, relation);
	}

	public Page<Errand> findAllWithoutNamespace(final Specification<ErrandEntity> specification, final String municipalityId, final Pageable pageable) {
		try {
			final var spec = buildMunicipalityIdFilter(municipalityId)
				.and(distinct());

			return errandRepository.findAll(specification != null ? spec.and(specification) : spec, pageable)
				.map(EntityMapper::toErrand);
		} catch (final PropertyReferenceException | PathElementException | InvalidDataAccessApiUsageException e) {
			throw Problem.valueOf(BAD_REQUEST, "Invalid filter parameter: " + e.getMessage());
		}
	}
}
