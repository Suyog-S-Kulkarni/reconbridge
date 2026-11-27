package com.suyog.reconbridge.application;

import com.suyog.reconbridge.application.exception.RunIdempotencyException;
import com.suyog.reconbridge.application.model.RunCreationResult;
import com.suyog.reconbridge.application.model.StoredReconciliationRun;
import com.suyog.reconbridge.persistence.repository.ReconciliationRunRequestRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ThreeSourceRunIdempotencyTest {

    private ReconciliationRunService runs;
    private ReconciliationRunRequestRepository requests;
    private IdempotentReconciliationRunService service;

    private final UUID tenant = UUID.randomUUID();
    private final UUID payment = UUID.randomUUID();
    private final UUID settlement = UUID.randomUUID();
    private final UUID bank = UUID.randomUUID();
    private final UUID runId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        runs = mock(ReconciliationRunService.class);
        requests = mock(ReconciliationRunRequestRepository.class);
        service = new IdempotentReconciliationRunService(runs, requests);
    }

    @Test
    void existingTwoSourceFingerprintStillReplays() {
        String hash = legacyHash();

        when(requests.acquireAndLock(tenant, "legacy-key", hash))
                .thenReturn(
                        new ReconciliationRunRequestRepository.RequestClaim(
                                hash, runId
                        )
                );

        StoredReconciliationRun stored = mock(StoredReconciliationRun.class);
        when(runs.get(tenant, runId)).thenReturn(stored);

        RunCreationResult result = service.create(
                tenant, "analyst", "legacy-key", settlement, bank
        );

        assertFalse(result.created());
        assertSame(stored, result.run());
        verify(runs).get(tenant, runId);
        verifyNoMoreInteractions(runs);
        verify(requests, never()).complete(
                any(), anyString(), anyString(), any()
        );
    }

    @Test
    void nullPaymentUsesLegacyCreationAndFingerprint() {
        String hash = legacyHash();

        when(requests.acquireAndLock(tenant, "legacy-new", hash))
                .thenReturn(
                        new ReconciliationRunRequestRepository.RequestClaim(
                                hash, null
                        )
                );

        StoredReconciliationRun stored = mock(StoredReconciliationRun.class);
        when(stored.id()).thenReturn(runId);
        when(runs.create(tenant, "analyst", settlement, bank))
                .thenReturn(stored);

        RunCreationResult result = service.create(
                tenant, "analyst", "legacy-new",
                null, settlement, bank
        );

        assertTrue(result.created());
        assertSame(stored, result.run());
        verify(requests).complete(tenant, "legacy-new", hash, runId);
        verify(runs, never()).createThreeSource(
                any(), anyString(), any(), any(), any()
        );
    }

    @Test
    void threeSourceCreationIncludesPaymentInFingerprint() {
        String hash = threeSourceHash(payment);

        when(requests.acquireAndLock(tenant, "three-new", hash))
                .thenReturn(
                        new ReconciliationRunRequestRepository.RequestClaim(
                                hash, null
                        )
                );

        StoredReconciliationRun stored = mock(StoredReconciliationRun.class);
        when(stored.id()).thenReturn(runId);
        when(runs.createThreeSource(
                tenant, "analyst", payment, settlement, bank
        )).thenReturn(stored);

        RunCreationResult result = service.create(
                tenant, "analyst", "three-new",
                payment, settlement, bank
        );

        assertTrue(result.created());
        assertSame(stored, result.run());
        verify(requests).complete(tenant, "three-new", hash, runId);
        verify(runs, never()).create(
                any(), anyString(), any(), any()
        );
    }

    @Test
    void threeSourceReplayReturnsOriginalWithoutMatchingAgain() {
        String hash = threeSourceHash(payment);

        when(requests.acquireAndLock(tenant, "three-replay", hash))
                .thenReturn(
                        new ReconciliationRunRequestRepository.RequestClaim(
                                hash, runId
                        )
                );

        StoredReconciliationRun stored = mock(StoredReconciliationRun.class);
        when(runs.get(tenant, runId)).thenReturn(stored);

        RunCreationResult result = service.create(
                tenant, "another-analyst", "three-replay",
                payment, settlement, bank
        );

        assertFalse(result.created());
        assertSame(stored, result.run());
        verify(runs).get(tenant, runId);
        verifyNoMoreInteractions(runs);
    }

    @Test
    void changingOnlyPaymentImportConflicts() {
        UUID changedPayment = UUID.randomUUID();
        String originalHash = threeSourceHash(payment);
        String changedHash = threeSourceHash(changedPayment);

        when(requests.acquireAndLock(tenant, "same-key", changedHash))
                .thenReturn(
                        new ReconciliationRunRequestRepository.RequestClaim(
                                originalHash, runId
                        )
                );

        RunIdempotencyException failure = assertThrows(
                RunIdempotencyException.class,
                () -> service.create(
                        tenant, "analyst", "same-key",
                        changedPayment, settlement, bank
                )
        );

        assertEquals(409, failure.getStatus());
        assertEquals("IDEMPOTENCY_KEY_CONFLICT", failure.getCode());
        verifyNoInteractions(runs);
    }

    @Test
    void addingPaymentToExistingTwoSourceKeyConflicts() {
        String newHash = threeSourceHash(payment);

        when(requests.acquireAndLock(tenant, "old-key", newHash))
                .thenReturn(
                        new ReconciliationRunRequestRepository.RequestClaim(
                                legacyHash(), runId
                        )
                );

        RunIdempotencyException failure = assertThrows(
                RunIdempotencyException.class,
                () -> service.create(
                        tenant, "analyst", "old-key",
                        payment, settlement, bank
                )
        );

        assertEquals(409, failure.getStatus());
        assertEquals("IDEMPOTENCY_KEY_CONFLICT", failure.getCode());
        verifyNoInteractions(runs);
    }

    @Test
    void creationFailureDoesNotCompleteClaim() {
        String hash = threeSourceHash(payment);

        when(requests.acquireAndLock(tenant, "failed-key", hash))
                .thenReturn(
                        new ReconciliationRunRequestRepository.RequestClaim(
                                hash, null
                        )
                );

        when(runs.createThreeSource(
                tenant, "analyst", payment, settlement, bank
        )).thenThrow(new IllegalStateException("Simulated persistence failure"));

        assertThrows(
                IllegalStateException.class,
                () -> service.create(
                        tenant, "analyst", "failed-key",
                        payment, settlement, bank
                )
        );

        verify(requests, never()).complete(
                any(), anyString(), anyString(), any()
        );
    }

    private String legacyHash() {
        return sha256(
                "CREATE_RECONCILIATION_RUN_V1\n"
                        + settlement + "\n" + bank
        );
    }

    private String threeSourceHash(UUID selectedPayment) {
        return sha256(
                "CREATE_RECONCILIATION_RUN_V2\n"
                        + selectedPayment + "\n"
                        + settlement + "\n" + bank
        );
    }

    private String sha256(String value) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(
                            value.getBytes(StandardCharsets.UTF_8)
                    )
            );
        } catch (Exception exception) {
            throw new AssertionError(exception);
        }
    }
}