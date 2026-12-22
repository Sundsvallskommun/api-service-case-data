package se.sundsvall.casedata.service.partyoverview;

import se.sundsvall.casedata.integration.db.model.ErrandEntity;

/**
 * Says that an errand has been created, changed or deleted, so that party-overview is told about it.
 * <p>
 * Sent by the service methods that change an errand, in their transaction. It is turned into an outbox row before the
 * transaction commits, and starts a run of the relay after. Separate from the {@link ErrandEntity} event that updates
 * the Camunda process, which is sent in other places. Carries no personal data.
 *
 * @param errandId       the id of the errand
 * @param municipalityId the municipality of the errand
 * @param namespace      the namespace of the errand
 * @param activityType   what happened to the errand
 * @param version        the version of the errand, set only for a deletion, since the errand is gone when the relay
 *                       runs
 */
public record ErrandChanged(Long errandId, String municipalityId, String namespace, ActivityType activityType, Long version) {

	/**
	 * What happened to the errand, sent as the type of the activity.
	 */
	public enum ActivityType {
		CREATED,
		UPDATED,
		DELETED
	}

	public static ErrandChanged created(final ErrandEntity errand) {
		return new ErrandChanged(errand.getId(), errand.getMunicipalityId(), errand.getNamespace(), ActivityType.CREATED, null);
	}

	public static ErrandChanged updated(final ErrandEntity errand) {
		return new ErrandChanged(errand.getId(), errand.getMunicipalityId(), errand.getNamespace(), ActivityType.UPDATED, null);
	}

	public static ErrandChanged deleted(final ErrandEntity errand) {
		return new ErrandChanged(errand.getId(), errand.getMunicipalityId(), errand.getNamespace(), ActivityType.DELETED, (long) errand.getVersion());
	}
}
