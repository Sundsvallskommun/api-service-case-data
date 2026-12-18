package se.sundsvall.casedata.service.util;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

class OrganizationNumberNormalizerTest {

	@ParameterizedTest
	@CsvSource({
		"5560360793,5560360793",
		"556036-0793,5560360793",
		"165560360793,5560360793",
		"16556036-0793,5560360793",
		"212000-0142,2120000142",
		// A sole trader's number, the owner's personal identity number with 10 or 12 digits
		"850709-9805,8507099805",
		"19850709-9805,198507099805",
		"198507099805,198507099805"
	})
	void normalize(final String organizationNumber, final String expected) {
		assertThat(OrganizationNumberNormalizer.normalize(organizationNumber)).contains(expected);
	}

	@ParameterizedTest
	@NullAndEmptySource
	@ValueSource(strings = {
		" ",
		// Wrong check digit
		"5560360794",
		"165560360794",
		// Wrong length
		"556036079",
		"55603607931",
		// Twelve digits that are neither 16 nor a personal identity number
		"185560360793",
		// Ten digits that are neither an organization number nor a personal identity number
		"4560360793",
		"abcdefghij",
		"556036 0793"
	})
	void normalizeWhenNotFollowingTheFormat(final String organizationNumber) {
		assertThat(OrganizationNumberNormalizer.normalize(organizationNumber)).isEmpty();
	}
}
