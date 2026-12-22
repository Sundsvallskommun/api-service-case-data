package se.sundsvall.casedata.apptest;

import generated.se.sundsvall.partyoverview.Activity;
import generated.se.sundsvall.partyoverview.Address;
import generated.se.sundsvall.partyoverview.AddressType;
import generated.se.sundsvall.partyoverview.ContactChannel;
import generated.se.sundsvall.partyoverview.ContactChannelType;
import generated.se.sundsvall.partyoverview.ObjectMessage;
import generated.se.sundsvall.partyoverview.Operation;
import generated.se.sundsvall.partyoverview.Party;
import generated.se.sundsvall.partyoverview.PartyType;
import generated.se.sundsvall.partyoverview.PerformedBy;
import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import net.javacrumbs.shedlock.core.DefaultLockingTaskExecutor;
import net.javacrumbs.shedlock.core.LockConfiguration;
import net.javacrumbs.shedlock.core.LockProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.connection.CachingConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.rabbitmq.RabbitMQContainer;
import se.sundsvall.casedata.Application;
import se.sundsvall.casedata.api.model.Stakeholder;
import se.sundsvall.casedata.integration.db.ErrandRepository;
import se.sundsvall.casedata.integration.db.PartyOverviewOutboxRepository;
import se.sundsvall.casedata.integration.db.model.PartyOverviewOutboxEntity;
import se.sundsvall.casedata.integration.db.model.enums.StakeholderType;
import se.sundsvall.casedata.service.StakeholderService;
import se.sundsvall.casedata.service.scheduler.partyoverview.PartyOverviewOutboxPublisher;
import se.sundsvall.dept44.test.AbstractAppTest;
import se.sundsvall.dept44.test.annotation.wiremock.WireMockAppTestSuite;
import tools.jackson.databind.json.JsonMapper;

import static generated.se.sundsvall.partyoverview.ObjectType.ERRAND;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.http.HttpMethod.DELETE;
import static org.springframework.http.HttpMethod.PATCH;
import static org.springframework.http.HttpMethod.POST;
import static org.springframework.http.HttpStatus.CREATED;
import static org.springframework.http.HttpStatus.NO_CONTENT;
import static org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE;
import static se.sundsvall.dept44.support.Identifier.HEADER_NAME;

/**
 * Publishing to party-overview against a real broker, declared as rabbitmq-topology declares it: the shared topic
 * exchange, with party-overview's queue bound with {@code #}. Casedata publishes with an AMQP user of its own, with
 * write on the exchange and nothing else.
 * <p>
 * The scheduled run is moved to once a year, so that every message here comes from a run after commit or from a run
 * the test starts itself. Everything is in one class, since {@code @DynamicPropertySource} gives a Spring context of
 * its
 * own. The methods run in name order, and the last one leaves the runs after commit paused.
 */
@WireMockAppTestSuite(files = "classpath:/PartyOverviewIT/", classes = Application.class)
@Sql({
	"/db/scripts/truncate.sql",
	"/db/scripts/partyOverviewIT-testdata.sql"
})
@TestMethodOrder(MethodOrderer.MethodName.class)
class PartyOverviewIT extends AbstractAppTest {

	// The version in the test environment and production
	private static final RabbitMQContainer BROKER = new RabbitMQContainer("rabbitmq:4.4.0-management");

	private static final String EXCHANGE = "api-fabriken.crm-object";
	private static final String QUEUE = "api-fabriken.party-overview.crm-object";
	private static final String USER = "api-fabriken-case-data";
	private static final String PASSWORD = "the-password";
	private static final String LOCK_NAME = "party_overview_outbox_publisher";
	private static final String SENT_BY = "type=adAccount; ann01and";
	private static final long WAIT_SECONDS = 30;
	private static final long QUIET_MILLIS = 3000;

	private static final JsonMapper JSON = JsonMapper.builder().build();
	private static final RabbitAdmin ADMIN;
	private static final RabbitTemplate BROKER_TEMPLATE;
	private static final TopicExchange TOPIC = new TopicExchange(EXCHANGE);
	private static final Queue PARTY_OVERVIEW_QUEUE = new Queue(QUEUE);

	static {
		BROKER.start();

		final var connectionFactory = new CachingConnectionFactory(BROKER.getHost(), BROKER.getAmqpPort());
		connectionFactory.setUsername(BROKER.getAdminUsername());
		connectionFactory.setPassword(BROKER.getAdminPassword());
		ADMIN = new RabbitAdmin(connectionFactory);
		BROKER_TEMPLATE = new RabbitTemplate(connectionFactory);
		declareTopology();

		try {
			BROKER.execInContainer("rabbitmqctl", "add_user", USER, PASSWORD);
			BROKER.execInContainer("rabbitmqctl", "set_permissions", "-p", "/", USER, "^$", "^api-fabriken\\.crm-object$", "^$");
		} catch (final IOException e) {
			throw new IllegalStateException(e);
		} catch (final InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException(e);
		}
	}

	@Autowired
	private ErrandRepository errandRepository;

	@Autowired
	private PartyOverviewOutboxRepository outboxRepository;

	@Autowired
	private PartyOverviewOutboxPublisher outboxPublisher;

	@Autowired
	private StakeholderService stakeholderService;

	@Autowired
	private LockProvider lockProvider;

	@Autowired
	private PlatformTransactionManager transactionManager;

	@DynamicPropertySource
	static void broker(final DynamicPropertyRegistry registry) {
		registry.add("dept44.rabbitmq.enabled", () -> true);
		// IPv4, since localhost also resolves to ::1, where the broker's port is not forwarded
		registry.add("spring.rabbitmq.host", PartyOverviewIT::brokerIpv4Address);
		registry.add("spring.rabbitmq.port", BROKER::getAmqpPort);
		registry.add("spring.rabbitmq.username", () -> USER);
		registry.add("spring.rabbitmq.password", () -> PASSWORD);
		registry.add("scheduler.party-overview-outbox-publisher.cron", () -> "0 0 0 1 1 *");
	}

	private static String brokerIpv4Address() {
		try {
			return Arrays.stream(InetAddress.getAllByName(BROKER.getHost()))
				.filter(Inet4Address.class::isInstance)
				.map(InetAddress::getHostAddress)
				.findFirst()
				.orElseThrow();
		} catch (final UnknownHostException e) {
			throw new IllegalStateException(e);
		}
	}

	private static void declareTopology() {
		ADMIN.declareExchange(TOPIC);
		ADMIN.declareQueue(PARTY_OVERVIEW_QUEUE);
		ADMIN.declareBinding(BindingBuilder.bind(PARTY_OVERVIEW_QUEUE).to(TOPIC).with("#"));
	}

	@BeforeEach
	void purge() {
		ADMIN.purgeQueue(QUEUE);
	}

	@Test
	void test01_aChangeToAPartyIsPublishedWithANewVersion() throws IOException {
		final var before = errandRepository.findById(1L).orElseThrow();

		setupCall()
			.withServicePath("/2281/SBK_MEX/errands/1/stakeholders/1")
			.withHttpMethod(PATCH)
			.withHeader(HEADER_NAME, SENT_BY)
			.withRequest("""
				{"type": "PERSON", "firstName": "Annika", "roles": ["APPLICANT"]}""")
			.withExpectedResponseStatus(NO_CONTENT)
			.sendRequest();

		// The version and updated of the errand change, though only a party changed
		final var after = errandRepository.findById(1L).orElseThrow();
		assertThat(after.getVersion()).isEqualTo(before.getVersion() + 1);
		assertThat(after.getUpdated()).isAfter(before.getUpdated());

		final var message = receive();
		final var properties = message.getMessageProperties();
		assertThat(properties.getReceivedExchange()).isEqualTo(EXCHANGE);
		assertThat(properties.getReceivedRoutingKey()).isEqualTo("errand.update");
		assertThat(properties.getContentType()).isEqualTo("application/json");
		assertThat(UUID.fromString(properties.getMessageId())).isNotNull();
		assertThat(properties.getHeaders())
			.containsEntry("cloudEvents:specversion", "1.0")
			.containsEntry("cloudEvents:id", properties.getMessageId())
			.containsEntry("cloudEvents:source", "CASE_DATA")
			.containsEntry("cloudEvents:type", "errand.update")
			.containsEntry("cloudEvents:subject", "1")
			.containsKey("cloudEvents:time")
			.containsKey("x-request-id");

		final var body = new String(message.getBody());
		assertThat(body).doesNotContain("Signatory Name", "secretKey", "secretValue", "A description that is never published", "joe01doe", "Joe");

		final var published = JSON.readValue(body, ObjectMessage.class);
		assertThat(published.getOperation()).isEqualTo(Operation.UPDATE);
		assertThat(published.getObjectType()).isEqualTo(ERRAND);
		assertThat(published.getMunicipalityId()).isEqualTo("2281");
		assertThat(published.getNamespace()).isEqualTo("SBK_MEX");
		assertThat(published.getObjectId()).isEqualTo("1");
		assertThat(published.getVersion()).isEqualTo(after.getVersion());
		assertThat(published.getSourceModified().toInstant()).isEqualTo(after.getUpdated().toInstant());
		assertThat(published.getActivities()).singleElement().satisfies(activity -> {
			assertThat(activity.getType()).isEqualTo("UPDATED");
			assertThat(activity.getPerformedBy()).isEqualTo(new PerformedBy().withType("AD_ACCOUNT").withValue("ann01and"));
		});
		assertThat(published.getObject().getReference()).isEqualTo("MEX-2026-000001");
		assertThat(published.getObject().getTitle()).isEqualTo("Markupplåtelse Storgatan");
		assertThat(published.getObject().getCategory()).isEqualTo("LEASE_REQUEST");
		assertThat(published.getObject().getStatus()).isEqualTo("Ärende inkommit");
		assertThat(published.getParties()).containsExactly(new Party()
			.withPartyId(UUID.fromString("8e2c9f0b-5a3d-4c11-9d0e-2f1b7a6c4d21"))
			.withPartyType(PartyType.PRIVATE)
			.withRoles(List.of("APPLICANT"))
			.withName("Annika Andersson")
			.withAddresses(List.of(new Address().withType(AddressType.POSTAL_ADDRESS).withStreet("Storgatan 1").withPostalCode("85230").withCity("Sundsvall").withCountry("Sverige")))
			.withContactChannels(List.of(
				new ContactChannel().withType(ContactChannelType.EMAIL).withValue("anna@example.com"),
				new ContactChannel().withType(ContactChannelType.PHONE).withValue("070-1234567"))));

		awaitEmptyOutbox();
		assertNoMoreMessages();
	}

	@Test
	void test02_aNewErrandIsPublishedWithItsCreation() throws IOException {
		setupCall()
			.withServicePath("/2281/SBK_MEX/errands")
			.withHttpMethod(POST)
			.withRequest("""
				{"caseType": "LEASE_REQUEST", "caseTitleAddition": "Lillgatan"}""")
			.withExpectedResponseStatus(CREATED)
			.sendRequest();

		final var published = JSON.readValue(receive().getBody(), ObjectMessage.class);
		assertThat(published.getOperation()).isEqualTo(Operation.UPDATE);
		assertThat(published.getObjectId()).isEqualTo("3");
		assertThat(published.getVersion()).isEqualTo(errandRepository.findById(3L).orElseThrow().getVersion());
		assertThat(published.getSourceModified()).isNotNull();
		assertThat(published.getObject().getTitle()).isEqualTo("Markupplåtelse Lillgatan");
		assertThat(published.getParties()).isEmpty();
		assertThat(published.getActivities()).singleElement().satisfies(activity -> {
			assertThat(activity.getType()).isEqualTo("CREATED");
			assertThat(activity.getPerformedBy()).isEqualTo(new PerformedBy().withType("SYSTEM"));
		});

		awaitEmptyOutbox();
		assertNoMoreMessages();
	}

	@Test
	void test03_aChangeThatIsRolledBackIsNotPublished() {
		setupCall()
			.withServicePath("/2281/SBK_MEX/errands")
			.withHttpMethod(POST)
			.withRequest("""
				{"caseType": "LEASE_REQUEST", "caseTitleAddition": "Lillgatan"}""")
			.withExpectedResponseStatus(SERVICE_UNAVAILABLE)
			.sendRequest();

		assertThat(errandRepository.findById(3L)).isEmpty();
		assertThat(outboxRepository.count()).isZero();
		assertNoMoreMessages();
	}

	@Test
	void test04_aRelayWaitsForAChangeThatIsNotCommitted() throws Exception {
		// A change that is committed and still waits in the outbox
		outboxRepository.saveAndFlush(PartyOverviewOutboxEntity.builder()
			.withObjectType("ERRAND")
			.withObjectId("1")
			.withMunicipalityId("2281")
			.withActivities(List.of(new Activity().withType("UPDATED").withPerformedBy(new PerformedBy().withType("SYSTEM")).withOccurredAt(OffsetDateTime.now(ZoneOffset.UTC))))
			.build());

		// A change that holds the errand and is not committed until the relay has started
		final var changed = new CountDownLatch(1);
		final var commit = new CountDownLatch(1);
		final var change = CompletableFuture.runAsync(() -> new TransactionTemplate(transactionManager).executeWithoutResult(_ -> {
			stakeholderService.update(1L, 1L, "2281", "SBK_MEX", Stakeholder.builder().withType(StakeholderType.PERSON).withFirstName("Annika").withRoles(List.of("APPLICANT")).build());
			changed.countDown();
			awaitLatch(commit);
		}));
		assertThat(changed.await(WAIT_SECONDS, SECONDS)).isTrue();

		final var run = CompletableFuture.runAsync(this::runRelayWithTheLock);

		// Nothing is sent while the change is not committed
		assertNoMoreMessages();
		assertThat(run).isNotDone();

		commit.countDown();
		change.get(WAIT_SECONDS, SECONDS);
		run.get(WAIT_SECONDS, SECONDS);

		// One message, with the new version and the activities of both changes
		final var published = JSON.readValue(receive().getBody(), ObjectMessage.class);
		assertThat(published.getVersion()).isEqualTo(errandRepository.findById(1L).orElseThrow().getVersion());
		assertThat(published.getParties()).extracting(Party::getName).containsExactly("Annika Andersson");
		assertThat(published.getActivities()).extracting(Activity::getType).containsExactly("UPDATED", "UPDATED");
		assertThat(outboxRepository.count()).isZero();
		assertNoMoreMessages();
	}

	@Test
	void test05_aNamespaceWithoutOptInPublishesOnlyTheDeletion() throws IOException {
		final var version = errandRepository.findById(2L).orElseThrow().getVersion();

		setupCall()
			.withServicePath("/2281/MY_NAMESPACE/errands/2/stakeholders/3")
			.withHttpMethod(PATCH)
			.withRequest("""
				{"type": "PERSON", "firstName": "Karl", "roles": ["APPLICANT"]}""")
			.withExpectedResponseStatus(NO_CONTENT)
			.sendRequest();

		// Notes give no outbox row either
		setupCall()
			.withServicePath("/2281/SBK_MEX/errands/1/notes")
			.withHttpMethod(PATCH)
			.withRequest("""
				{"title": "A note", "text": "The text of the note", "noteType": "INTERNAL"}""")
			.withExpectedResponseStatus(CREATED)
			.sendRequest();

		assertThat(outboxRepository.count()).isZero();
		assertNoMoreMessages();

		setupCall()
			.withServicePath("/2281/MY_NAMESPACE/errands/2")
			.withHttpMethod(DELETE)
			.withExpectedResponseStatus(NO_CONTENT)
			.sendRequest();

		final var message = receive();
		assertThat(message.getMessageProperties().getReceivedRoutingKey()).isEqualTo("errand.delete");
		final var published = JSON.readValue(message.getBody(), ObjectMessage.class);
		assertThat(published.getOperation()).isEqualTo(Operation.DELETE);
		assertThat(published.getObjectId()).isEqualTo("2");
		assertThat(published.getVersion()).isEqualTo(version + 1L);
		assertThat(published.getActivities()).extracting(Activity::getType).containsExactly("DELETED");

		awaitEmptyOutbox();
		assertNoMoreMessages();
	}

	@Test
	void test06_aConfidentialErrandIsPublishedAsDeleteUntilTheFlagIsRemoved() throws IOException {
		final var version = errandRepository.findById(1L).orElseThrow().getVersion();

		patchErrand("{\"confidential\": true}");
		final var hidden = JSON.readValue(receive().getBody(), ObjectMessage.class);
		assertThat(hidden.getOperation()).isEqualTo(Operation.DELETE);
		assertThat(hidden.getVersion()).isGreaterThan(version);
		assertThat(hidden.getParties()).isNull();
		assertThat(hidden.getObject()).isNull();
		awaitEmptyOutbox();

		patchErrand("{\"confidential\": false}");
		final var shown = JSON.readValue(receive().getBody(), ObjectMessage.class);
		assertThat(shown.getOperation()).isEqualTo(Operation.UPDATE);
		assertThat(shown.getVersion()).isGreaterThan(hidden.getVersion());
		assertThat(shown.getParties()).hasSize(1);
		awaitEmptyOutbox();

		setupCall()
			.withServicePath("/2281/SBK_MEX/errands/1")
			.withHttpMethod(DELETE)
			.withExpectedResponseStatus(NO_CONTENT)
			.sendRequest();
		final var deleted = JSON.readValue(receive().getBody(), ObjectMessage.class);
		assertThat(deleted.getOperation()).isEqualTo(Operation.DELETE);
		assertThat(deleted.getVersion()).isEqualTo(shown.getVersion());
		assertThat(deleted.getActivities()).extracting(Activity::getType).containsExactly("DELETED");

		awaitEmptyOutbox();
		assertNoMoreMessages();
	}

	/**
	 * Last, since it leaves the runs after commit paused.
	 */
	@Test
	void test07_aFailedPublishStaysInTheOutboxAndIsSentOnTheNextRun() throws IOException {
		// A publish to an exchange that is gone is nacked, as when the broker refuses it
		ADMIN.deleteExchange(EXCHANGE);
		try {
			setupCall()
				.withServicePath("/2281/SBK_MEX/errands/1/stakeholders/1")
				.withHttpMethod(PATCH)
				.withRequest("""
					{"type": "PERSON", "firstName": "Annika", "roles": ["APPLICANT"]}""")
				.withExpectedResponseStatus(NO_CONTENT)
				.sendRequest();

			await().atMost(WAIT_SECONDS, SECONDS).until(outboxPublisher::isPaused);
			assertThat(outboxRepository.count()).isOne();
		} finally {
			declareTopology();
		}

		// The runs after commit are paused, so the row waits for the scheduled run
		setupCall()
			.withServicePath("/2281/SBK_MEX/errands/1/stakeholders/1")
			.withHttpMethod(PATCH)
			.withRequest("""
				{"type": "PERSON", "firstName": "Anna", "roles": ["APPLICANT"]}""")
			.withExpectedResponseStatus(NO_CONTENT)
			.sendRequest();
		assertNoMoreMessages();
		assertThat(outboxRepository.count()).isEqualTo(2);

		runRelayWithTheLock();

		final var published = JSON.readValue(receive().getBody(), ObjectMessage.class);
		assertThat(published.getVersion()).isEqualTo(errandRepository.findById(1L).orElseThrow().getVersion());
		assertThat(published.getParties()).extracting(Party::getName).containsExactly("Anna Andersson");
		assertThat(published.getActivities()).extracting(Activity::getType).containsExactly("UPDATED", "UPDATED");
		assertThat(outboxRepository.count()).isZero();
	}

	private void patchErrand(final String request) {
		setupCall()
			.withServicePath("/2281/SBK_MEX/errands/1")
			.withHttpMethod(PATCH)
			.withRequest(request)
			.withExpectedResponseStatus(NO_CONTENT)
			.sendRequest();
	}

	/**
	 * Runs the relay as the scheduled run does, with the lock that the runs after commit also take.
	 */
	private void runRelayWithTheLock() {
		new DefaultLockingTaskExecutor(lockProvider).executeWithLock((Runnable) outboxPublisher::publishWaiting, new LockConfiguration(Instant.now(), LOCK_NAME, Duration.ofMinutes(5), Duration.ZERO));
	}

	private static Message receive() {
		final var message = BROKER_TEMPLATE.receive(QUEUE, SECONDS.toMillis(WAIT_SECONDS));
		assertThat(message).as("A message on party-overview's queue").isNotNull();
		return message;
	}

	private static void assertNoMoreMessages() {
		assertThat(BROKER_TEMPLATE.receive(QUEUE, QUIET_MILLIS)).as("No more messages on party-overview's queue").isNull();
	}

	private void awaitEmptyOutbox() {
		await().atMost(WAIT_SECONDS, SECONDS).until(() -> outboxRepository.count() == 0);
	}

	private static void awaitLatch(final CountDownLatch latch) {
		try {
			assertThat(latch.await(WAIT_SECONDS, SECONDS)).isTrue();
		} catch (final InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException(e);
		}
	}
}
