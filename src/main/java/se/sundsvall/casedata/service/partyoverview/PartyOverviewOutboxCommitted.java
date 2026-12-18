package se.sundsvall.casedata.service.partyoverview;

/**
 * Says that a transaction that wrote to the party-overview outbox has committed, so that the relay can run at once
 * instead of waiting for its schedule.
 * <p>
 * Carries nothing. The relay reads the rows again, so the signal may come late, twice or not at all.
 */
public record PartyOverviewOutboxCommitted() {
}
