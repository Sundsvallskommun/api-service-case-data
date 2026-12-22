package se.sundsvall.casedata.service;

import java.util.List;
import java.util.Optional;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import se.sundsvall.casedata.api.model.Stakeholder;
import se.sundsvall.casedata.integration.db.ErrandRepository;
import se.sundsvall.casedata.integration.db.StakeholderRepository;
import se.sundsvall.casedata.integration.db.model.ErrandEntity;
import se.sundsvall.casedata.integration.db.model.StakeholderEntity;
import se.sundsvall.casedata.service.partyoverview.ErrandChanged;
import se.sundsvall.casedata.service.util.mappers.EntityMapper;
import se.sundsvall.dept44.problem.Problem;

import static java.time.OffsetDateTime.now;
import static java.time.ZoneId.systemDefault;
import static java.util.Collections.emptyList;
import static org.springframework.http.HttpStatus.NOT_FOUND;
import static se.sundsvall.casedata.service.util.Constants.ERRAND_ENTITY_NOT_FOUND;
import static se.sundsvall.casedata.service.util.Constants.STAKEHOLDER_WITH_ID_X_WAS_NOT_FOUND_ON_ERRAND_WITH_ID_X;
import static se.sundsvall.casedata.service.util.mappers.EntityMapper.toStakeholder;
import static se.sundsvall.casedata.service.util.mappers.EntityMapper.toStakeholderEntity;
import static se.sundsvall.casedata.service.util.mappers.PatchMapper.patchStakeholder;
import static se.sundsvall.casedata.service.util.mappers.PutMapper.putStakeholder;

@Service
@Transactional
public class StakeholderService {

	private final StakeholderRepository stakeholderRepository;
	private final ErrandRepository errandRepository;
	private final ApplicationEventPublisher applicationEventPublisher;

	public StakeholderService(final StakeholderRepository stakeholderRepository, final ErrandRepository errandRepository,
		final ApplicationEventPublisher applicationEventPublisher) {
		this.stakeholderRepository = stakeholderRepository;
		this.errandRepository = errandRepository;
		this.applicationEventPublisher = applicationEventPublisher;
	}

	public List<Stakeholder> findStakeholders(final Long errandId, final String municipalityId, final String namespace) {
		final var errand = findErrandEntity(errandId, municipalityId, namespace, false);

		final List<StakeholderEntity> stakeholderList = Optional.ofNullable(errand.getStakeholders()).orElse(emptyList());
		if (stakeholderList.isEmpty()) {
			return emptyList();
		}
		return stakeholderList.stream().map(EntityMapper::toStakeholder).toList();
	}

	public List<Stakeholder> findStakeholdersByRole(final Long errandId, final String stakeholderRole, final String municipalityId, final String namespace) {

		final var errand = findErrandEntity(errandId, municipalityId, namespace, false);

		final List<StakeholderEntity> stakeholderList = Optional.ofNullable(errand.getStakeholders())
			.orElse(emptyList())
			.stream()
			.filter(stakeholder -> stakeholder.getRoles().contains(stakeholderRole))
			.toList();

		if (stakeholderList.isEmpty()) {
			return emptyList();
		}

		return stakeholderList.stream().map(EntityMapper::toStakeholder).toList();
	}

	public Stakeholder findStakeholder(final Long errandId, final Long id, final String municipalityId, final String namespace) {
		final var errand = findErrandEntity(errandId, municipalityId, namespace, false);

		return toStakeholder(Optional.ofNullable(errand.getStakeholders())
			.orElse(emptyList()).stream()
			.filter(stakeholder -> stakeholder.getId().equals(id))
			.findFirst()
			.orElseThrow(() -> Problem.valueOf(NOT_FOUND, STAKEHOLDER_WITH_ID_X_WAS_NOT_FOUND_ON_ERRAND_WITH_ID_X.formatted(id, errandId))));
	}

	public void update(final Long errandId, final Long stakeholderId, final String municipalityId, final String namespace, final Stakeholder stakeholder) {
		final var errand = findErrandEntity(errandId, municipalityId, namespace, true);
		final var entity = Optional.ofNullable(errand.getStakeholders())
			.orElse(emptyList()).stream()
			.filter(stakeholderEntity -> stakeholderEntity.getId().equals(stakeholderId))
			.findFirst()
			.orElseThrow(() -> Problem.valueOf(NOT_FOUND, STAKEHOLDER_WITH_ID_X_WAS_NOT_FOUND_ON_ERRAND_WITH_ID_X.formatted(stakeholderId, errandId)));

		patchStakeholder(entity, stakeholder);
		stakeholderRepository.save(entity);
		// StakeholderListener sets updated on the errand during the flush, too late for the errand to be saved. Set here, so
		// that its version and sourceModified change as well
		errand.setUpdated(now(systemDefault()));
		publishChange(errand);
	}

	public void replaceOnErrand(final Long errandId, final Long id, final String municipalityId, final String namespace, final Stakeholder stakeholder) {
		final var errand = findErrandEntity(errandId, municipalityId, namespace, true);

		final var entity = Optional.ofNullable(errand.getStakeholders())
			.orElse(emptyList()).stream()
			.filter(stakeholderEntity -> stakeholderEntity.getId().equals(id))
			.findFirst()
			.orElseThrow(() -> Problem.valueOf(NOT_FOUND, STAKEHOLDER_WITH_ID_X_WAS_NOT_FOUND_ON_ERRAND_WITH_ID_X.formatted(id, errandId)));

		putStakeholder(entity, stakeholder);
		stakeholderRepository.save(entity);
		// StakeholderListener sets updated on the errand during the flush, too late for the errand to be saved. Set here, so
		// that its version and sourceModified change as well
		errand.setUpdated(now(systemDefault()));
		publishChange(errand);
	}

	public void delete(final Long errandId, final String municipalityId, final String namespace, final Long stakeholderId) {
		final var errand = findErrandEntity(errandId, municipalityId, namespace, true);

		final var stakeholderToRemove = Optional.ofNullable(errand.getStakeholders())
			.orElse(emptyList()).stream()
			.filter(stakeholder -> stakeholder.getId().equals(stakeholderId))
			.findFirst().orElseThrow(() -> Problem.valueOf(NOT_FOUND, STAKEHOLDER_WITH_ID_X_WAS_NOT_FOUND_ON_ERRAND_WITH_ID_X.formatted(stakeholderId, errandId)));

		errand.getStakeholders().remove(stakeholderToRemove);
		publishChange(errand);
		errandRepository.saveAndFlush(errand);
		applicationEventPublisher.publishEvent(errand);
	}

	public Stakeholder addToErrand(final Long errandId, final String municipalityId, final String namespace, final Stakeholder stakeholder) {
		final var oldErrand = findErrandEntity(errandId, municipalityId, namespace, true);
		final var stakeholderEntity = toStakeholderEntity(stakeholder, municipalityId, namespace);

		stakeholderEntity.setErrand(oldErrand);
		oldErrand.getStakeholders().add(stakeholderEntity);
		publishChange(oldErrand);
		final var updatedErrand = errandRepository.saveAndFlush(oldErrand);
		applicationEventPublisher.publishEvent(updatedErrand);

		return toStakeholder(stakeholderEntity);
	}

	public void replaceOnErrand(final Long errandId, final String municipalityId, final String namespace, final List<Stakeholder> stakeholders) {
		final var oldErrand = findErrandEntity(errandId, municipalityId, namespace, true);
		oldErrand.getStakeholders().clear();

		stakeholders.stream()
			.map(stakeholder -> toStakeholderEntity(stakeholder, municipalityId, namespace))
			.toList()
			.forEach(stakeholder -> {
				stakeholder.setErrand(oldErrand);
				oldErrand.getStakeholders().add(stakeholder);
			});

		publishChange(oldErrand);
		final var updatedErrand = errandRepository.saveAndFlush(oldErrand);
		applicationEventPublisher.publishEvent(updatedErrand);
	}

	/**
	 * Tells party-overview that the parties of the errand have changed.
	 */
	private void publishChange(final ErrandEntity errand) {
		applicationEventPublisher.publishEvent(ErrandChanged.updated(errand));
	}

	private ErrandEntity findErrandEntity(final Long errandId, final String municipalityId, final String namespace, boolean locking) {
		if (locking) {
			return errandRepository.findWithPessimisticLockingByIdAndMunicipalityIdAndNamespace(errandId, municipalityId, namespace)
				.orElseThrow(() -> Problem.valueOf(NOT_FOUND, ERRAND_ENTITY_NOT_FOUND.formatted(errandId, namespace, municipalityId)));
		} else {
			return errandRepository.findByIdAndMunicipalityIdAndNamespace(errandId, municipalityId, namespace)
				.orElseThrow(() -> Problem.valueOf(NOT_FOUND, ERRAND_ENTITY_NOT_FOUND.formatted(errandId, namespace, municipalityId)));
		}
	}
}
