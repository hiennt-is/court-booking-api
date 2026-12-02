package com.example.courtbooking.court;

import java.util.Optional;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

public interface CourtRepository extends JpaRepository<Court, Long>, JpaSpecificationExecutor<Court> {
    Optional<Court> findByIdAndActiveTrue(Long id);

    /**
     * SELECT ... FOR UPDATE: locks this court's row until the transaction ends.
     * Two people booking the SAME court are processed one after the other;
     * bookings on DIFFERENT courts still run in parallel.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from Court c where c.id = :id and c.active = true")
    Optional<Court> findActiveByIdForUpdate(Long id);
}
