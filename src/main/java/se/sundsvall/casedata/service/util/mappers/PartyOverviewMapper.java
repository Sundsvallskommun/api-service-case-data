package se.sundsvall.casedata.service.util.mappers;

import generated.se.sundsvall.partyoverview.Activity;
import generated.se.sundsvall.partyoverview.Address;
import generated.se.sundsvall.partyoverview.AddressType;
import generated.se.sundsvall.partyoverview.ContactChannel;
import generated.se.sundsvall.partyoverview.ContactChannelType;
import generated.se.sundsvall.partyoverview.ObjectDetails;
import generated.se.sundsvall.partyoverview.ObjectMessage;
import generated.se.sundsvall.partyoverview.Party;
import generated.se.sundsvall.partyoverview.PartyType;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import org.apache.commons.lang3.StringUtils;
import se.sundsvall.casedata.integration.db.model.AddressEntity;
import se.sundsvall.casedata.integration.db.model.ContactInformationEntity;
import se.sundsvall.casedata.integration.db.model.ErrandEntity;
import se.sundsvall.casedata.integration.db.model.StakeholderEntity;
import se.sundsvall.casedata.integration.db.model.StatusEntity;
import se.sundsvall.casedata.integration.db.model.enums.AddressCategory;
import se.sundsvall.casedata.integration.db.model.enums.ContactType;
import se.sundsvall.casedata.service.util.OrganizationNumberNormalizer;

import static generated.se.sundsvall.partyoverview.ObjectType.ERRAND;
import static generated.se.sundsvall.partyoverview.Operation.DELETE;
import static generated.se.sundsvall.partyoverview.Operation.UPDATE;
import static java.util.Optional.ofNullable;
import static java.util.function.Predicate.not;
import static org.apache.commons.lang3.StringUtils.isBlank;
import static org.apache.commons.lang3.StringUtils.isNotBlank;
import static org.apache.commons.lang3.StringUtils.trimToNull;
import static org.apache.commons.lang3.StringUtils.truncate;
import static se.sundsvall.casedata.api.model.validation.enums.StakeholderRole.ADMINISTRATOR;
import static se.sundsvall.casedata.integration.db.model.enums.StakeholderType.ORGANIZATION;

/**
 * Maps an errand to the message party-overview receives, as {@code party-overview-messages.yaml} defines it.
 * <p>
 * Handlers, that is stakeholders with the role {@code ADMINISTRATOR} or an AD account, are never sent, and nor are
 * extra parameters or the authorized signatory. A personId is sent as partyId only when it is a UUID, and an
 * organization number as legalId only when the partyId is missing and the number follows the format. Text fields are
 * cut to the lengths the format allows. Nothing here logs.
 */
public final class PartyOverviewMapper {

	static final int MAX_ADDRESSES = 10;
	static final OffsetDateTime NEVER_MODIFIED = OffsetDateTime.ofInstant(Instant.EPOCH, ZoneOffset.UTC);

	private static final int SHORT_TEXT_LENGTH = 255;
	private static final int TITLE_LENGTH = 512;
	private static final int ROLE_LENGTH = 64;
	private static final int POSTAL_CODE_LENGTH = 16;

	private PartyOverviewMapper() {}

	/**
	 * The whole state of an errand, published as {@code UPDATE}.
	 *
	 * @param  errand              the errand
	 * @param  caseTypeDisplayName the display name of the errand's case type, or null
	 * @param  activities          what happened to the errand since it was last published
	 * @return                     the message
	 */
	public static ObjectMessage toUpdateMessage(final ErrandEntity errand, final String caseTypeDisplayName, final List<Activity> activities) {
		return new ObjectMessage()
			.withOperation(UPDATE)
			.withObjectType(ERRAND)
			.withMunicipalityId(errand.getMunicipalityId())
			.withNamespace(errand.getNamespace())
			.withObjectId(String.valueOf(errand.getId()))
			.withVersion((long) errand.getVersion())
			.withSourceModified(toSourceModified(errand))
			.withActivities(activities)
			.withObject(new ObjectDetails()
				.withReference(truncate(errand.getErrandNumber(), SHORT_TEXT_LENGTH))
				.withTitle(toTitle(caseTypeDisplayName, errand.getCaseTitleAddition()))
				.withCategory(truncate(errand.getCaseType(), SHORT_TEXT_LENGTH))
				.withStatus(ofNullable(errand.getStatus()).map(StatusEntity::getStatusType).map(status -> truncate(status, SHORT_TEXT_LENGTH)).orElse(null))
				.withSourceCreated(errand.getCreated()))
			.withParties(toParties(errand.getStakeholders()));
	}

	/**
	 * An errand that still exists but is not to be seen in party-overview, since it is confidential or its namespace has
	 * no opt-in, published as {@code DELETE}. Carries neither the errand's details nor its parties.
	 *
	 * @param  errand     the errand
	 * @param  activities what happened to the errand since it was last published
	 * @return            the message
	 */
	public static ObjectMessage toDeleteMessage(final ErrandEntity errand, final List<Activity> activities) {
		return new ObjectMessage()
			.withOperation(DELETE)
			.withObjectType(ERRAND)
			.withMunicipalityId(errand.getMunicipalityId())
			.withNamespace(errand.getNamespace())
			.withObjectId(String.valueOf(errand.getId()))
			.withVersion((long) errand.getVersion())
			.withSourceModified(toSourceModified(errand))
			.withActivities(activities);
	}

	/**
	 * An errand that has been deleted, published as {@code DELETE} with the version saved when it was deleted.
	 *
	 * @param  errandId       the id of the errand
	 * @param  municipalityId the municipality of the errand
	 * @param  version        the version of the errand when it was deleted
	 * @param  activities     what happened to the errand since it was last published
	 * @return                the message
	 */
	public static ObjectMessage toDeleteMessage(final String errandId, final String municipalityId, final long version, final List<Activity> activities) {
		return new ObjectMessage()
			.withOperation(DELETE)
			.withObjectType(ERRAND)
			.withMunicipalityId(municipalityId)
			.withObjectId(errandId)
			.withVersion(version)
			.withActivities(activities);
	}

	/**
	 * When the errand was last changed, or created if it has not been changed. An errand that has neither, which only old
	 * errands can lack, gets 1970-01-01, as the format asks, so that it never counts as the newest.
	 */
	static OffsetDateTime toSourceModified(final ErrandEntity errand) {
		return Stream.of(errand.getUpdated(), errand.getCreated())
			.filter(Objects::nonNull)
			.findFirst()
			.orElse(NEVER_MODIFIED);
	}

	/**
	 * The routing key of a message, {@code <objectType>.<operation>} in lower case.
	 */
	public static String toRoutingKey(final ObjectMessage message) {
		return (message.getObjectType().value() + "." + message.getOperation().value()).toLowerCase();
	}

	static String toTitle(final String caseTypeDisplayName, final String caseTitleAddition) {
		return toText(String.join(" ", Stream.of(caseTypeDisplayName, caseTitleAddition)
			.map(StringUtils::trimToNull)
			.filter(Objects::nonNull)
			.toList()), TITLE_LENGTH);
	}

	/**
	 * The parties of the errand, never null, since a missing list fails the message and an empty one means that the
	 * errand has no parties.
	 */
	static List<Party> toParties(final List<StakeholderEntity> stakeholders) {
		return ofNullable(stakeholders).orElse(List.of()).stream()
			.filter(Objects::nonNull)
			.filter(stakeholder -> !isHandler(stakeholder))
			.map(PartyOverviewMapper::toParty)
			.toList();
	}

	private static boolean isHandler(final StakeholderEntity stakeholder) {
		return isNotBlank(stakeholder.getAdAccount()) || ofNullable(stakeholder.getRoles()).orElse(List.of()).stream()
			.anyMatch(ADMINISTRATOR.name()::equalsIgnoreCase);
	}

	static Party toParty(final StakeholderEntity stakeholder) {
		final var partyType = toPartyType(stakeholder);
		final var party = new Party()
			.withRoles(toRoles(stakeholder.getRoles()))
			.withName(toName(stakeholder))
			.withAddresses(toAddresses(stakeholder.getAddresses()))
			.withContactChannels(toContactChannels(stakeholder.getContactInformation()));

		// A party whose type cannot be mapped is sent without ids
		if (partyType == null) {
			return party;
		}

		final var partyId = toPartyId(stakeholder.getPersonId());
		if (partyId.isPresent()) {
			return party.withPartyType(partyType).withPartyId(partyId.get());
		}

		// An organization number is an enterprise's, also a sole trader's
		if (PartyType.ENTERPRISE == partyType) {
			return party.withPartyType(partyType).withLegalId(OrganizationNumberNormalizer.normalize(stakeholder.getOrganizationNumber()).orElse(null));
		}
		return party.withPartyType(partyType);
	}

	private static PartyType toPartyType(final StakeholderEntity stakeholder) {
		return switch (stakeholder.getType()) {
			case PERSON -> PartyType.PRIVATE;
			case ORGANIZATION -> PartyType.ENTERPRISE;
			case null -> null;
		};
	}

	private static Optional<UUID> toPartyId(final String personId) {
		try {
			return ofNullable(personId).map(String::trim).map(UUID::fromString)
				// UUID.fromString accepts forms like 1-1-1-1-1, so the value must also be written as a UUID
				.filter(uuid -> uuid.toString().equalsIgnoreCase(personId.trim()));
		} catch (final IllegalArgumentException _) {
			return Optional.empty();
		}
	}

	private static List<String> toRoles(final List<String> roles) {
		return ofNullable(roles).orElse(List.of()).stream()
			.map(StringUtils::trimToNull)
			.filter(Objects::nonNull)
			.map(role -> truncate(role, ROLE_LENGTH))
			.distinct()
			.toList();
	}

	private static String toName(final StakeholderEntity stakeholder) {
		if (ORGANIZATION == stakeholder.getType()) {
			return toText(stakeholder.getOrganizationName(), SHORT_TEXT_LENGTH);
		}
		return toText(String.join(" ", Stream.of(stakeholder.getFirstName(), stakeholder.getLastName())
			.map(StringUtils::trimToNull)
			.filter(Objects::nonNull)
			.toList()), SHORT_TEXT_LENGTH);
	}

	/**
	 * Every address of the party with its category as type, without the empty ones and the duplicates, and at most
	 * {@value #MAX_ADDRESSES}. Null when there is none, which party-overview reads as no addresses.
	 */
	static List<Address> toAddresses(final List<AddressEntity> addresses) {
		final var result = ofNullable(addresses).orElse(List.of()).stream()
			.filter(Objects::nonNull)
			.map(PartyOverviewMapper::toAddress)
			.filter(address -> Stream.of(address.getCareOf(), address.getStreet(), address.getPostalCode(), address.getCity(), address.getCountry()).anyMatch(Objects::nonNull))
			.distinct()
			.limit(MAX_ADDRESSES)
			.toList();
		return nullIfEmpty(result);
	}

	private static Address toAddress(final AddressEntity address) {
		final var street = String.join(" ", Stream.of(address.getStreet(), address.getHouseNumber())
			.map(StringUtils::trimToNull)
			.filter(Objects::nonNull)
			.toList());
		return new Address()
			.withType(toAddressType(address.getAddressCategory()))
			.withCareOf(toText(address.getCareOf(), SHORT_TEXT_LENGTH))
			.withStreet(toText(street, SHORT_TEXT_LENGTH))
			.withPostalCode(toText(address.getPostalCode(), POSTAL_CODE_LENGTH))
			.withCity(toText(address.getCity(), SHORT_TEXT_LENGTH))
			.withCountry(toText(address.getCountry(), SHORT_TEXT_LENGTH));
	}

	/**
	 * The type of an address, {@code POSTAL_ADDRESS} when it has no category. A new category fails the build here, so that
	 * it is mapped or left out on purpose.
	 */
	private static AddressType toAddressType(final AddressCategory category) {
		return switch (category) {
			case null -> AddressType.POSTAL_ADDRESS;
			case POSTAL_ADDRESS -> AddressType.POSTAL_ADDRESS;
			case INVOICE_ADDRESS -> AddressType.INVOICE_ADDRESS;
			case VISITING_ADDRESS -> AddressType.VISITING_ADDRESS;
		};
	}

	/**
	 * The e-mail addresses and phone numbers of the party, each once. Null when there is none.
	 */
	static List<ContactChannel> toContactChannels(final List<ContactInformationEntity> contactInformation) {
		final var result = ofNullable(contactInformation).orElse(List.of()).stream()
			.filter(Objects::nonNull)
			.filter(channel -> channel.getContactType() != null && !isBlank(channel.getValue()))
			.map(channel -> new ContactChannel()
				.withType(toContactChannelType(channel.getContactType()))
				.withValue(toText(channel.getValue(), SHORT_TEXT_LENGTH)))
			.distinct()
			.toList();
		return nullIfEmpty(result);
	}

	private static ContactChannelType toContactChannelType(final ContactType contactType) {
		return switch (contactType) {
			case CELLPHONE, PHONE -> ContactChannelType.PHONE;
			case EMAIL -> ContactChannelType.EMAIL;
		};
	}

	private static <T> List<T> nullIfEmpty(final List<T> list) {
		return Optional.of(list).filter(not(List::isEmpty)).orElse(null);
	}

	private static String toText(final String value, final int maxLength) {
		return truncate(trimToNull(value), maxLength);
	}
}
