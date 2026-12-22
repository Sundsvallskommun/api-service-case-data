package se.sundsvall.casedata.service.scheduler.partyoverview;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.boot.health.contributor.Status;
import se.sundsvall.casedata.integration.db.PartyOverviewOutboxRepository;
import se.sundsvall.casedata.integration.db.model.PartyOverviewOutboxEntity;
import se.sundsvall.casedata.integration.partyoverview.PartyOverviewProperties;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PartyOverviewOutboxHealthIndicatorTest {

	@Mock
	private PartyOverviewOutboxRepository outboxRepositoryMock;

	private PartyOverviewOutboxHealthIndicator healthIndicator;

	@BeforeEach
	void setUp() {
		final var properties = new PartyOverviewProperties(Set.of("SBK_MEX"), new PartyOverviewProperties.OutboxPublisher(500, Duration.ofMinutes(4), Duration.ofMinutes(15)));
		healthIndicator = new PartyOverviewOutboxHealthIndicator(outboxRepositoryMock, properties);
	}

	@Test
	void downWhenTheOldestRowIsTooOld() {
		when(outboxRepositoryMock.findFirstByOrderByIdAsc()).thenReturn(Optional.of(PartyOverviewOutboxEntity.builder().withCreated(OffsetDateTime.now().minusMinutes(16)).build()));

		final var health = healthIndicator.health();

		assertThat(health.getStatus()).isEqualTo(Status.DOWN);
		assertThat(health.getDetails()).containsKey("reason");
		assertThat((String) health.getDetails().get("reason")).contains("more than PT15M ago");
	}

	@Test
	void upWhenTheOldestRowIsRecent() {
		when(outboxRepositoryMock.findFirstByOrderByIdAsc()).thenReturn(Optional.of(PartyOverviewOutboxEntity.builder().withCreated(OffsetDateTime.now().minusMinutes(14)).build()));

		assertThat(healthIndicator.health().getStatus()).isEqualTo(Status.UP);
	}

	@Test
	void upWhenTheOutboxIsEmpty() {
		when(outboxRepositoryMock.findFirstByOrderByIdAsc()).thenReturn(Optional.empty());

		assertThat(healthIndicator.health().getStatus()).isEqualTo(Status.UP);
	}
}
