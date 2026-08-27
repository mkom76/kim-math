package com.example.repository;

import com.example.entity.GuardianInvitation;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import jakarta.persistence.LockModeType;

import java.util.Optional;

public interface GuardianInvitationRepository extends JpaRepository<GuardianInvitation, Long> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<GuardianInvitation> findByTokenHash(String tokenHash);
}
