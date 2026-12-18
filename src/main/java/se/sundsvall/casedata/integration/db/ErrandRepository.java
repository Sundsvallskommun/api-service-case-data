package se.sundsvall.casedata.integration.db;

import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import jakarta.persistence.LockModeType;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import org.javers.spring.annotation.JaversSpringDataAuditable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import se.sundsvall.casedata.integration.db.model.ErrandEntity;

@JaversSpringDataAuditable
@CircuitBreaker(name = "errandRepository")
public interface ErrandRepository extends JpaRepository<ErrandEntity, Long>, JpaSpecificationExecutor<ErrandEntity> {

	Page<ErrandEntity> findAllByIdInAndMunicipalityIdAndNamespace(final List<Long> id, final String municipalityId, final String namespace, final Pageable pageable);

	Optional<ErrandEntity> findTopByMunicipalityIdAndNamespaceAndCreatedIsAfterOrderByCreatedDesc(final String municipalityId, final String namespace, final OffsetDateTime created);

	Optional<ErrandEntity> findByExternalCaseId(final String externalCaseId);

	Optional<ErrandEntity> findByErrandNumber(final String errandNumber);

	@Lock(LockModeType.PESSIMISTIC_WRITE)
	Optional<ErrandEntity> findWithPessimisticLockingByErrandNumber(final String errandNumber);

	Optional<ErrandEntity> findByIdAndMunicipalityIdAndNamespace(final Long id, final String municipalityId, final String namespace);

	@Lock(LockModeType.PESSIMISTIC_WRITE)
	Optional<ErrandEntity> findWithPessimisticLockingByIdAndMunicipalityIdAndNamespace(final Long id, final String municipalityId, final String namespace);

	boolean existsByIdAndMunicipalityIdAndNamespace(final Long id, final String municipalityId, final String namespace);

	@Lock(LockModeType.PESSIMISTIC_WRITE)
	List<ErrandEntity> findAllBySuspendedToBefore(OffsetDateTime now);

	/**
	 * Takes a shared lock on the row of the errand, which MariaDB writes as {@code lock in share mode}. Reads nothing but
	 * the id, so that no other row is locked along with it.
	 *
	 * @param  id the id of the errand
	 * @return    the id, or empty if the errand does not exist
	 */
	@Lock(LockModeType.PESSIMISTIC_READ)
	@Query("select e.id from ErrandEntity e where e.id = :id")
	Optional<Long> lockSharedById(@Param("id") Long id);

}
