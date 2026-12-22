package se.sundsvall.casedata.service.util;

import java.util.Optional;
import java.util.regex.Pattern;
import se.sundsvall.dept44.common.validators.annotation.impl.ValidOrganizationNumberConstraintValidator;
import se.sundsvall.dept44.common.validators.annotation.impl.ValidPersonalNumberConstraintValidator;

/**
 * Puts an organization number in the format party-overview takes as the legalId of an enterprise.
 * <p>
 * Hyphens are removed, and a leading {@code 16} on a number with 12 digits. What is left must be an organization number
 * with 10 digits, as dept44's {@code ValidOrganizationNumber}, or the personal identity number of a sole trader with 10
 * or 12 digits, and the check digit must be right by the Luhn algorithm on the last ten digits. A number that does not
 * is not sent. The number is never put in a log line or an exception.
 */
public final class OrganizationNumberNormalizer {

	private static final ValidOrganizationNumberConstraintValidator ORGANIZATION_NUMBER = new ValidOrganizationNumberConstraintValidator();
	private static final ValidPersonalNumberConstraintValidator PERSONAL_IDENTITY_NUMBER = new ValidPersonalNumberConstraintValidator();
	private static final Pattern TEN_DIGIT_PERSONAL_IDENTITY_NUMBER = Pattern.compile("\\d{2}[01]\\d{7}");
	private static final String ORGANIZATION_NUMBER_PREFIX = "16";
	private static final int PREFIXED_LENGTH = 12;
	private static final int CHECKED_LENGTH = 10;

	private OrganizationNumberNormalizer() {}

	/**
	 * @param  organizationNumber the organization number as the errand has it, or null
	 * @return                    the number in the format of a legalId, or empty if it does not follow the format
	 */
	public static Optional<String> normalize(final String organizationNumber) {
		return Optional.ofNullable(organizationNumber)
			.map(number -> number.replace("-", ""))
			.map(OrganizationNumberNormalizer::withoutPrefix)
			.filter(OrganizationNumberNormalizer::hasFormat)
			.filter(OrganizationNumberNormalizer::hasValidCheckDigit);
	}

	private static String withoutPrefix(final String number) {
		if (number.length() == PREFIXED_LENGTH && number.startsWith(ORGANIZATION_NUMBER_PREFIX)) {
			return number.substring(ORGANIZATION_NUMBER_PREFIX.length());
		}
		return number;
	}

	private static boolean hasFormat(final String number) {
		return ORGANIZATION_NUMBER.isValid(number) || PERSONAL_IDENTITY_NUMBER.isValid(number) || TEN_DIGIT_PERSONAL_IDENTITY_NUMBER.matcher(number).matches();
	}

	private static boolean hasValidCheckDigit(final String number) {
		final var digits = number.substring(number.length() - CHECKED_LENGTH);
		var sum = 0;
		for (var i = 0; i < digits.length(); i++) {
			var digit = digits.charAt(i) - '0';
			if (i % 2 == 0) {
				digit *= 2;
				if (digit > 9) {
					digit -= 9;
				}
			}
			sum += digit;
		}
		return sum % 10 == 0;
	}
}
