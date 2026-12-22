package se.sundsvall.casedata.service.partyoverview;

import org.junit.jupiter.api.Test;
import se.sundsvall.casedata.integration.db.model.ErrandEntity;

import static org.assertj.core.api.Assertions.assertThat;
import static se.sundsvall.casedata.service.partyoverview.ErrandChanged.ActivityType.CREATED;
import static se.sundsvall.casedata.service.partyoverview.ErrandChanged.ActivityType.DELETED;
import static se.sundsvall.casedata.service.partyoverview.ErrandChanged.ActivityType.UPDATED;

class ErrandChangedTest {

	private static final ErrandEntity ERRAND = ErrandEntity.builder()
		.withId(123L)
		.withVersion(7)
		.withMunicipalityId("2281")
		.withNamespace("SBK_MEX")
		.build();

	@Test
	void created() {
		assertThat(ErrandChanged.created(ERRAND)).isEqualTo(new ErrandChanged(123L, "2281", "SBK_MEX", CREATED, null));
	}

	@Test
	void updated() {
		assertThat(ErrandChanged.updated(ERRAND)).isEqualTo(new ErrandChanged(123L, "2281", "SBK_MEX", UPDATED, null));
	}

	@Test
	void deletedCarriesTheVersion() {
		assertThat(ErrandChanged.deleted(ERRAND)).isEqualTo(new ErrandChanged(123L, "2281", "SBK_MEX", DELETED, 7L));
	}
}
