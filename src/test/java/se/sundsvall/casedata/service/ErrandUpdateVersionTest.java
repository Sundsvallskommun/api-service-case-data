package se.sundsvall.casedata.service;

import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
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
import se.sundsvall.casedata.api.model.Facility;
import se.sundsvall.casedata.api.model.PatchErrand;
import se.sundsvall.casedata.api.model.Status;
import se.sundsvall.casedata.integration.eventlog.EventlogIntegration;
import se.sundsvall.casedata.integration.parkingpermit.ParkingPermitIntegration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.boot.test.context.SpringBootTest.WebEnvironment.MOCK;
import static se.sundsvall.casedata.TestUtil.MUNICIPALITY_ID;
import static se.sundsvall.casedata.TestUtil.NAMESPACE;

/**
 * A patch of an errand is one update of the errand, also counting the update that the notification causes. The entity
 * listeners make their changes when Hibernate flushes, so it is tested with a database and not with mocked
 * repositories.
 */
@SpringBootTest(classes = Application.class, webEnvironment = MOCK)
@ActiveProfiles("junit")
@Sql({
	"/db/scripts/truncate.sql", "/db/scripts/testdata-junit.sql"
})
class ErrandUpdateVersionTest {

	private static final long ERRAND_ID = 1L;
	private static final int VERSION = 10;
	private static final String HANDLER = "WSO2_handler";
	private static final String CAMUNDA = "WSO2_Camunda";

	@Autowired
	private ErrandService errandService;

	@Autowired
	private JdbcTemplate jdbcTemplate;

	@MockitoSpyBean
	private IncomingRequestFilter incomingRequestFilterSpy;

	@MockitoBean
	private ParkingPermitIntegration parkingPermitIntegrationMock;

	@MockitoBean
	private EventlogIntegration eventlogIntegrationMock;

	// Looks up the user of the request, who may be left on the thread by another test
	@MockitoBean
	private EmployeeService employeeServiceMock;

	@ParameterizedTest
	@MethodSource("patches")
	void aPatchByAHandlerGivesOneNewVersion(final PatchErrand patch) {
		update(patch, CAMUNDA, HANDLER);

		assertThat(version()).isEqualTo(VERSION + 1);
		assertThat(notificationSubTypes()).containsExactly("ERRAND");
		verify(parkingPermitIntegrationMock).updateProcess(any());
	}

	@ParameterizedTest
	@MethodSource("patches")
	void aPatchByCamundaGivesOneNewVersion(final PatchErrand patch) {
		update(patch, HANDLER, CAMUNDA);

		assertThat(version()).isEqualTo(VERSION + 1);
		assertThat(notificationSubTypes()).containsExactly("SYSTEM");
		verify(parkingPermitIntegrationMock, times(0)).updateProcess(any());
	}

	private static Stream<Arguments> patches() {
		return Stream.of(
			Arguments.of(PatchErrand.builder().withDescription("description").build()),
			Arguments.of(PatchErrand.builder().withStatus(Status.builder().withStatusType("status").build()).build()),
			Arguments.of(PatchErrand.builder().withExtraParameters(List.of(ExtraParameter.builder().withKey("key").withValues(List.of("value")).build())).build()),
			Arguments.of(PatchErrand.builder().withFacilities(List.of(Facility.builder().withDescription("facility").build())).build()),
			Arguments.of(PatchErrand.builder().build()));
	}

	private void update(final PatchErrand patch, final String updatedBefore, final String caller) {
		jdbcTemplate.update("delete from notification where errand_id = ?", ERRAND_ID);
		jdbcTemplate.update("update errand set updated_by_client = ?, version = ? where id = ?", updatedBefore, VERSION, ERRAND_ID);
		doReturn(caller).when(incomingRequestFilterSpy).getSubscriber();

		errandService.update(ERRAND_ID, MUNICIPALITY_ID, NAMESPACE, patch);
	}

	private int version() {
		return jdbcTemplate.queryForObject("select version from errand where id = ?", Integer.class, ERRAND_ID);
	}

	private List<String> notificationSubTypes() {
		return jdbcTemplate.queryForList("select sub_type from notification where errand_id = ?", String.class, ERRAND_ID);
	}
}
