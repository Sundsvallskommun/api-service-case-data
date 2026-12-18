package se.sundsvall.casedata.service.util.mappers;

import generated.se.sundsvall.partyoverview.Activity;
import generated.se.sundsvall.partyoverview.Address;
import generated.se.sundsvall.partyoverview.AddressType;
import generated.se.sundsvall.partyoverview.ContactChannel;
import generated.se.sundsvall.partyoverview.ContactChannelType;
import generated.se.sundsvall.partyoverview.Party;
import generated.se.sundsvall.partyoverview.PartyType;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import se.sundsvall.casedata.integration.db.model.AddressEntity;
import se.sundsvall.casedata.integration.db.model.ContactInformationEntity;
import se.sundsvall.casedata.integration.db.model.ErrandEntity;
import se.sundsvall.casedata.integration.db.model.StakeholderEntity;
import se.sundsvall.casedata.integration.db.model.StatusEntity;
import se.sundsvall.casedata.integration.db.model.enums.AddressCategory;
import se.sundsvall.casedata.integration.db.model.enums.StakeholderType;
import tools.jackson.databind.json.JsonMapper;

import static generated.se.sundsvall.partyoverview.ObjectType.ERRAND;
import static generated.se.sundsvall.partyoverview.Operation.DELETE;
import static generated.se.sundsvall.partyoverview.Operation.UPDATE;
import static org.assertj.core.api.Assertions.assertThat;
import static se.sundsvall.casedata.integration.db.model.enums.AddressCategory.INVOICE_ADDRESS;
import static se.sundsvall.casedata.integration.db.model.enums.AddressCategory.VISITING_ADDRESS;
import static se.sundsvall.casedata.integration.db.model.enums.ContactType.CELLPHONE;
import static se.sundsvall.casedata.integration.db.model.enums.ContactType.EMAIL;
import static se.sundsvall.casedata.integration.db.model.enums.ContactType.PHONE;
import static se.sundsvall.casedata.integration.db.model.enums.StakeholderType.ORGANIZATION;
import static se.sundsvall.casedata.integration.db.model.enums.StakeholderType.PERSON;

class PartyOverviewMapperTest {

	private static final OffsetDateTime CREATED = OffsetDateTime.parse("2026-11-18T08:00:00+01:00");
	private static final OffsetDateTime UPDATED = OffsetDateTime.parse("2026-11-20T10:15:30.123+01:00");
	private static final String PARTY_ID = "8e2c9f0b-5a3d-4c11-9d0e-2f1b7a6c4d21";
	private static final List<Activity> ACTIVITIES = List.of(new Activity().withType("UPDATED").withOccurredAt(UPDATED));

	@Test
	void toUpdateMessage() {
		final var errand = errand();

		final var message = PartyOverviewMapper.toUpdateMessage(errand, "Markupplåtelse", ACTIVITIES);

		assertThat(message.getOperation()).isEqualTo(UPDATE);
		assertThat(message.getObjectType()).isEqualTo(ERRAND);
		assertThat(message.getMunicipalityId()).isEqualTo("2281");
		assertThat(message.getNamespace()).isEqualTo("SBK_MEX");
		assertThat(message.getObjectId()).isEqualTo("123");
		assertThat(message.getVersion()).isEqualTo(7L);
		assertThat(message.getSourceModified()).isEqualTo(UPDATED);
		assertThat(message.getActivities()).isEqualTo(ACTIVITIES);
		assertThat(message.getObject().getReference()).isEqualTo("MEX-2026-000001");
		assertThat(message.getObject().getTitle()).isEqualTo("Markupplåtelse Storgatan");
		assertThat(message.getObject().getCategory()).isEqualTo("LEASE_REQUEST");
		assertThat(message.getObject().getStatus()).isEqualTo("Ärende inkommit");
		assertThat(message.getObject().getSourceCreated()).isEqualTo(CREATED);
		assertThat(message.getObject().getValidFrom()).isNull();
		assertThat(message.getObject().getValidTo()).isNull();
		assertThat(message.getParties()).containsExactly(new Party()
			.withPartyId(UUID.fromString(PARTY_ID))
			.withPartyType(PartyType.PRIVATE)
			.withRoles(List.of("APPLICANT"))
			.withName("Anna Andersson")
			.withAddresses(List.of(new Address().withType(AddressType.POSTAL_ADDRESS).withCareOf("c/o Berg").withStreet("Storgatan 1").withPostalCode("85230").withCity("Sundsvall").withCountry("Sverige")))
			.withContactChannels(List.of(new ContactChannel().withType(ContactChannelType.EMAIL).withValue("anna@example.com"))));
	}

	@Test
	void toUpdateMessageNeverSendsExtraParametersAuthorizedSignatoryOrADescription() {
		final var errand = errand();
		errand.setDescription("A description of the errand");
		errand.setExternalCaseId("external-case-id");
		errand.setPhase("Aktualisering");
		errand.getStakeholders().getFirst().setAuthorizedSignatory("Signatory Name");
		errand.getStakeholders().getFirst().setExtraParameters(Map.of("secretKey", "secretValue"));

		final var json = JsonMapper.builder().build().writeValueAsString(PartyOverviewMapper.toUpdateMessage(errand, null, ACTIVITIES));

		assertThat(json).doesNotContain("A description of the errand", "external-case-id", "Aktualisering", "Signatory Name", "secretKey", "secretValue", "authorizedSignatory", "extraParameters");
	}

	@Test
	void toUpdateMessageWithoutUpdated() {
		final var errand = errand();
		errand.setUpdated(null);

		assertThat(PartyOverviewMapper.toUpdateMessage(errand, null, ACTIVITIES).getSourceModified()).isEqualTo(CREATED);
	}

	@Test
	void toUpdateMessageWithoutUpdatedOrCreated() {
		final var errand = errand();
		errand.setUpdated(null);
		errand.setCreated(null);

		final var message = PartyOverviewMapper.toUpdateMessage(errand, null, ACTIVITIES);

		assertThat(message.getSourceModified()).isEqualTo(OffsetDateTime.parse("1970-01-01T00:00:00Z"));
		assertThat(message.getObject().getSourceCreated()).isNull();
		assertThat(PartyOverviewMapper.toDeleteMessage(errand, ACTIVITIES).getSourceModified()).isEqualTo(OffsetDateTime.parse("1970-01-01T00:00:00Z"));
	}

	@Test
	void toUpdateMessageWithoutStakeholders() {
		final var errand = errand();
		errand.setStakeholders(null);
		errand.setStatus(null);

		final var message = PartyOverviewMapper.toUpdateMessage(errand, null, ACTIVITIES);

		assertThat(message.getParties()).isNotNull().isEmpty();
		assertThat(message.getObject().getStatus()).isNull();
	}

	@ParameterizedTest
	@MethodSource("titles")
	void toTitle(final String displayName, final String caseTitleAddition, final String expected) {
		assertThat(PartyOverviewMapper.toTitle(displayName, caseTitleAddition)).isEqualTo(expected);
	}

	private static Stream<Arguments> titles() {
		return Stream.of(
			Arguments.of("Markupplåtelse", "Storgatan", "Markupplåtelse Storgatan"),
			Arguments.of("Markupplåtelse", null, "Markupplåtelse"),
			Arguments.of(" Markupplåtelse ", " ", "Markupplåtelse"),
			Arguments.of(null, "Storgatan", "Storgatan"),
			Arguments.of(null, null, null),
			Arguments.of("a".repeat(300), "b".repeat(300), ("a".repeat(300) + " " + "b".repeat(300)).substring(0, 512)));
	}

	@Test
	void handlersAreNeverSent() {
		final var administrator = stakeholder(PERSON).withRoles(List.of("administrator")).build();
		final var withAdAccount = stakeholder(PERSON).withAdAccount("joe01doe").build();
		final var applicant = stakeholder(PERSON).build();

		assertThat(PartyOverviewMapper.toParties(new ArrayList<>(List.of(administrator, withAdAccount, applicant))))
			.extracting(Party::getName)
			.containsExactly("Anna Andersson");
	}

	@ParameterizedTest
	@MethodSource("ids")
	void toPartyIds(final StakeholderType type, final String personId, final String organizationNumber, final PartyType expectedType, final UUID expectedPartyId, final String expectedLegalId) {
		final var party = PartyOverviewMapper.toParty(stakeholder(type).withPersonId(personId).withOrganizationNumber(organizationNumber).build());

		assertThat(party.getPartyType()).isEqualTo(expectedType);
		assertThat(party.getPartyId()).isEqualTo(expectedPartyId);
		assertThat(party.getLegalId()).isEqualTo(expectedLegalId);
	}

	private static Stream<Arguments> ids() {
		final var partyId = UUID.fromString(PARTY_ID);
		return Stream.of(
			Arguments.of(PERSON, PARTY_ID, null, PartyType.PRIVATE, partyId, null),
			Arguments.of(PERSON, PARTY_ID.toUpperCase(), null, PartyType.PRIVATE, partyId, null),
			// A personId that is not a UUID is never sent
			Arguments.of(PERSON, "198507099805", null, PartyType.PRIVATE, null, null),
			Arguments.of(PERSON, "1-1-1-1-1", null, PartyType.PRIVATE, null, null),
			// A person's organization number is not sent
			Arguments.of(PERSON, null, "556036-0793", PartyType.PRIVATE, null, null),
			// The organization number only when the partyId is missing
			Arguments.of(ORGANIZATION, PARTY_ID, "556036-0793", PartyType.ENTERPRISE, partyId, null),
			Arguments.of(ORGANIZATION, null, "16556036-0793", PartyType.ENTERPRISE, null, "5560360793"),
			Arguments.of(ORGANIZATION, "not-a-uuid", "19850709-9805", PartyType.ENTERPRISE, null, "198507099805"),
			Arguments.of(ORGANIZATION, null, "556036-0794", PartyType.ENTERPRISE, null, null),
			// A type that cannot be mapped gives a party without ids
			Arguments.of(null, PARTY_ID, "556036-0793", null, null, null));
	}

	@Test
	void toPartyName() {
		assertThat(PartyOverviewMapper.toParty(stakeholder(ORGANIZATION).withOrganizationName(" Företaget AB ").build()).getName()).isEqualTo("Företaget AB");
		assertThat(PartyOverviewMapper.toParty(stakeholder(PERSON).withFirstName(null).build()).getName()).isEqualTo("Andersson");
		assertThat(PartyOverviewMapper.toParty(stakeholder(PERSON).withFirstName(null).withLastName(" ").build()).getName()).isNull();
		assertThat(PartyOverviewMapper.toParty(stakeholder(PERSON).withFirstName("a".repeat(300)).build()).getName()).hasSize(255);
	}

	@Test
	void toPartyRoles() {
		final var party = PartyOverviewMapper.toParty(stakeholder(PERSON).withRoles(new ArrayList<>(Stream.of(" APPLICANT ", "", "APPLICANT", "r".repeat(70), null).toList())).build());

		assertThat(party.getRoles()).containsExactly("APPLICANT", "r".repeat(64));
	}

	@Test
	void toContactChannels() {
		final var channels = PartyOverviewMapper.toContactChannels(new ArrayList<>(Stream.of(
			ContactInformationEntity.builder().withContactType(CELLPHONE).withValue("070-1234567").build(),
			ContactInformationEntity.builder().withContactType(PHONE).withValue("070-1234567").build(),
			ContactInformationEntity.builder().withContactType(PHONE).withValue("060-123456").build(),
			ContactInformationEntity.builder().withContactType(EMAIL).withValue("anna@example.com").build(),
			ContactInformationEntity.builder().withContactType(EMAIL).withValue(" ").build(),
			ContactInformationEntity.builder().withContactType(null).withValue("unknown").build(),
			null).toList()));

		assertThat(channels).containsExactly(
			new ContactChannel().withType(ContactChannelType.PHONE).withValue("070-1234567"),
			new ContactChannel().withType(ContactChannelType.PHONE).withValue("060-123456"),
			new ContactChannel().withType(ContactChannelType.EMAIL).withValue("anna@example.com"));
	}

	@Test
	void toContactChannelsWhenThereAreNone() {
		assertThat(PartyOverviewMapper.toContactChannels(null)).isNull();
		assertThat(PartyOverviewMapper.toContactChannels(List.of(ContactInformationEntity.builder().withContactType(EMAIL).build()))).isNull();
	}

	@Test
	void toAddresses() {
		final var addresses = PartyOverviewMapper.toAddresses(new ArrayList<>(Stream.of(
			AddressEntity.builder().withAddressCategory(VISITING_ADDRESS).withStreet("Storgatan").withHouseNumber("1").withPostalCode("85230").withCity("Sundsvall").build(),
			AddressEntity.builder().withAddressCategory(VISITING_ADDRESS).withStreet("Storgatan ").withHouseNumber(" 1").withPostalCode("85230").withCity("Sundsvall").build(),
			AddressEntity.builder().withAddressCategory(INVOICE_ADDRESS).withStreet("Box 123").withPostalCode("85102").withCity("Sundsvall").withPropertyDesignation("Sundsvall 1:1").build(),
			AddressEntity.builder().withStreet("Lillgatan").withPostalCode("1".repeat(20)).build(),
			AddressEntity.builder().withAddressCategory(INVOICE_ADDRESS).withApartmentNumber("1001").withAttention("Ekonomi").build(),
			null).toList()));

		assertThat(addresses).containsExactly(
			new Address().withType(AddressType.VISITING_ADDRESS).withStreet("Storgatan 1").withPostalCode("85230").withCity("Sundsvall"),
			new Address().withType(AddressType.INVOICE_ADDRESS).withStreet("Box 123").withPostalCode("85102").withCity("Sundsvall"),
			new Address().withType(AddressType.POSTAL_ADDRESS).withStreet("Lillgatan").withPostalCode("1".repeat(16)));
	}

	@ParameterizedTest
	@EnumSource(AddressCategory.class)
	void toAddressesSendsTheCategoryAsType(final AddressCategory category) {
		final var addresses = PartyOverviewMapper.toAddresses(List.of(AddressEntity.builder().withAddressCategory(category).withStreet("Storgatan").build()));

		assertThat(addresses).extracting(Address::getType).containsExactly(AddressType.fromValue(category.name()));
	}

	@Test
	void toAddressesKeepsAtMostTen() {
		final var addresses = PartyOverviewMapper.toAddresses(IntStream.rangeClosed(1, 12)
			.mapToObj(number -> AddressEntity.builder().withStreet("Storgatan").withHouseNumber(String.valueOf(number)).build())
			.toList());

		assertThat(addresses).hasSize(PartyOverviewMapper.MAX_ADDRESSES)
			.extracting(Address::getStreet)
			.startsWith("Storgatan 1")
			.endsWith("Storgatan 10");
	}

	@Test
	void toAddressesWhenThereAreNone() {
		assertThat(PartyOverviewMapper.toAddresses(null)).isNull();
		assertThat(PartyOverviewMapper.toAddresses(List.of(AddressEntity.builder().withAddressCategory(INVOICE_ADDRESS).build()))).isNull();
	}

	@Test
	void toDeleteMessageOfAnErrandThatIsNotToBeSeen() {
		final var errand = errand();

		final var message = PartyOverviewMapper.toDeleteMessage(errand, ACTIVITIES);

		assertThat(message.getOperation()).isEqualTo(DELETE);
		assertThat(message.getObjectType()).isEqualTo(ERRAND);
		assertThat(message.getMunicipalityId()).isEqualTo("2281");
		assertThat(message.getNamespace()).isEqualTo("SBK_MEX");
		assertThat(message.getObjectId()).isEqualTo("123");
		assertThat(message.getVersion()).isEqualTo(7L);
		assertThat(message.getSourceModified()).isEqualTo(UPDATED);
		assertThat(message.getActivities()).isEqualTo(ACTIVITIES);
		assertThat(message.getObject()).isNull();
		assertThat(message.getParties()).isNull();
	}

	@Test
	void toDeleteMessageOfADeletedErrand() {
		final var message = PartyOverviewMapper.toDeleteMessage("123", "2281", 9L, ACTIVITIES);

		assertThat(message.getOperation()).isEqualTo(DELETE);
		assertThat(message.getObjectType()).isEqualTo(ERRAND);
		assertThat(message.getMunicipalityId()).isEqualTo("2281");
		assertThat(message.getNamespace()).isNull();
		assertThat(message.getObjectId()).isEqualTo("123");
		assertThat(message.getVersion()).isEqualTo(9L);
		assertThat(message.getSourceModified()).isNull();
		assertThat(message.getActivities()).isEqualTo(ACTIVITIES);
		assertThat(message.getObject()).isNull();
		assertThat(message.getParties()).isNull();
	}

	@Test
	void toRoutingKey() {
		assertThat(PartyOverviewMapper.toRoutingKey(PartyOverviewMapper.toUpdateMessage(errand(), null, ACTIVITIES))).isEqualTo("errand.update");
		assertThat(PartyOverviewMapper.toRoutingKey(PartyOverviewMapper.toDeleteMessage(errand(), ACTIVITIES))).isEqualTo("errand.delete");
	}

	private static ErrandEntity errand() {
		return ErrandEntity.builder()
			.withId(123L)
			.withVersion(7)
			.withErrandNumber("MEX-2026-000001")
			.withMunicipalityId("2281")
			.withNamespace("SBK_MEX")
			.withCaseType("LEASE_REQUEST")
			.withCaseTitleAddition("Storgatan")
			.withStatus(StatusEntity.builder().withStatusType("Ärende inkommit").build())
			.withCreated(CREATED)
			.withUpdated(UPDATED)
			.withStakeholders(new ArrayList<>(List.of(stakeholder(PERSON)
				.withAddresses(List.of(AddressEntity.builder().withCareOf("c/o Berg").withStreet("Storgatan").withHouseNumber("1").withPostalCode("85230").withCity("Sundsvall").withCountry("Sverige").build()))
				.withContactInformation(List.of(ContactInformationEntity.builder().withContactType(EMAIL).withValue("anna@example.com").build()))
				.build())))
			.build();
	}

	private static StakeholderEntity.StakeholderEntityBuilder stakeholder(final StakeholderType type) {
		return StakeholderEntity.builder()
			.withType(type)
			.withPersonId(PARTY_ID)
			.withFirstName("Anna")
			.withLastName("Andersson")
			.withRoles(List.of("APPLICANT"));
	}
}
