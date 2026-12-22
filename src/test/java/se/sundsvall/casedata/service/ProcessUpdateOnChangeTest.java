package se.sundsvall.casedata.service;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.context.jdbc.Sql;
import se.sundsvall.casedata.Application;
import se.sundsvall.casedata.api.filter.IncomingRequestFilter;
import se.sundsvall.casedata.api.model.ExtraParameter;
import se.sundsvall.casedata.api.model.PatchErrand;
import se.sundsvall.casedata.api.model.Stakeholder;
import se.sundsvall.casedata.integration.parkingpermit.ParkingPermitIntegration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.boot.test.context.SpringBootTest.WebEnvironment.MOCK;
import static se.sundsvall.casedata.TestUtil.MUNICIPALITY_ID;
import static se.sundsvall.casedata.TestUtil.NAMESPACE;
import static se.sundsvall.casedata.TestUtil.createStakeholder;
import static se.sundsvall.casedata.integration.db.model.enums.StakeholderType.PERSON;

/**
 * When a change to an errand updates its process. That depends on updatedByClient, which the entity listeners set when
 * Hibernate flushes, so it is tested with a database and not with mocked repositories.
 */
@SpringBootTest(classes = Application.class, webEnvironment = MOCK)
@ActiveProfiles("junit")
@Sql({
	"/db/scripts/truncate.sql", "/db/scripts/testdata-junit.sql"
})
class ProcessUpdateOnChangeTest {

	private static final long ERRAND_ID = 1L;
	private static final int VERSION = 10;
	private static final String HANDLER = "WSO2_handler";
	private static final String CAMUNDA = "WSO2_Camunda";

	@Autowired
	private StakeholderService stakeholderService;

	@Autowired
	private ErrandService errandService;

	@Autowired
	private JdbcTemplate jdbcTemplate;

	@MockitoSpyBean
	private IncomingRequestFilter incomingRequestFilterSpy;

	@MockitoBean
	private ParkingPermitIntegration parkingPermitIntegrationMock;

	// Looks up the user of the request, who may be left on the thread by another test
	@MockitoBean
	private EmployeeService employeeServiceMock;

	@BeforeEach
	void setUp() {
		stakeholderService.replaceOnErrand(ERRAND_ID, MUNICIPALITY_ID, NAMESPACE, List.of(stakeholder()));
	}

	@ParameterizedTest
	@CsvSource({
		CAMUNDA + "," + HANDLER + ",1",
		HANDLER + "," + CAMUNDA + ",0"
	})
	void aChangeUpdatesTheProcessUnlessCamundaMadeIt(final String updatedBefore, final String caller, final int updates) {
		assertProcessUpdates(updatedBefore, caller, updates, () -> stakeholderService.addToErrand(ERRAND_ID, MUNICIPALITY_ID, NAMESPACE, stakeholder()));
		assertThat(version()).isEqualTo(VERSION + 1);

		assertProcessUpdates(updatedBefore, caller, updates, () -> stakeholderService.replaceOnErrand(ERRAND_ID, MUNICIPALITY_ID, NAMESPACE, List.of(stakeholder())));
		assertThat(version()).isEqualTo(VERSION + 1);

		assertProcessUpdates(updatedBefore, caller, updates, () -> stakeholderService.delete(ERRAND_ID, MUNICIPALITY_ID, NAMESPACE, stakeholderId()));
		assertThat(version()).isEqualTo(VERSION + 1);

		assertProcessUpdates(updatedBefore, caller, updates, () -> errandService.update(ERRAND_ID, MUNICIPALITY_ID, NAMESPACE, PatchErrand.builder()
			.withExtraParameters(List.of(ExtraParameter.builder().withKey("key").withValues(List.of("value")).build()))
			.build()));
	}

	/**
	 * Nothing changes, so the client that made the last change still decides.
	 */
	@ParameterizedTest
	@CsvSource({
		CAMUNDA + "," + HANDLER + ",0",
		HANDLER + "," + CAMUNDA + ",1"
	})
	void replacingNoStakeholdersWithNoneLeavesTheErrandAsItIs(final String updatedBefore, final String caller, final int updates) {
		stakeholderService.replaceOnErrand(ERRAND_ID, MUNICIPALITY_ID, NAMESPACE, List.of());

		assertProcessUpdates(updatedBefore, caller, updates, () -> stakeholderService.replaceOnErrand(ERRAND_ID, MUNICIPALITY_ID, NAMESPACE, List.of()));

		assertThat(version()).isEqualTo(VERSION);
	}

	@Test
	void aChangeToOneStakeholderGivesANewVersionButNoProcessUpdate() {
		assertProcessUpdates(CAMUNDA, HANDLER, 0, () -> stakeholderService.update(ERRAND_ID, stakeholderId(), MUNICIPALITY_ID, NAMESPACE, Stakeholder.builder().withFirstName("Patched").build()));
		assertThat(version()).isEqualTo(VERSION + 1);

		assertProcessUpdates(CAMUNDA, HANDLER, 0, () -> stakeholderService.replaceOnErrand(ERRAND_ID, stakeholderId(), MUNICIPALITY_ID, NAMESPACE, stakeholder()));
		assertThat(version()).isEqualTo(VERSION + 1);
	}

	private void assertProcessUpdates(final String updatedBefore, final String caller, final int updates, final Runnable change) {
		jdbcTemplate.update("update errand set updated_by_client = ?, version = ? where id = ?", updatedBefore, VERSION, ERRAND_ID);
		doReturn(caller).when(incomingRequestFilterSpy).getSubscriber();
		clearInvocations(parkingPermitIntegrationMock);

		change.run();

		verify(parkingPermitIntegrationMock, times(updates)).updateProcess(any());
	}

	private int version() {
		return jdbcTemplate.queryForObject("select version from errand where id = ?", Integer.class, ERRAND_ID);
	}

	private long stakeholderId() {
		return jdbcTemplate.queryForObject("select max(id) from stakeholder where errand_id = ?", Long.class, ERRAND_ID);
	}

	private static Stakeholder stakeholder() {
		return createStakeholder(PERSON, new ArrayList<>(List.of("APPLICANT")));
	}
}
