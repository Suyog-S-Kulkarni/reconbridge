package com.suyog.reconbridge.application;

import com.suyog.reconbridge.application.exception.ReconciliationRunNotFoundException;
import com.suyog.reconbridge.application.model.BankReconciliationPreview;
import com.suyog.reconbridge.application.model.StoredReconciliationRun;
import com.suyog.reconbridge.application.model.ThreeSourceReconciliationPreview;
import com.suyog.reconbridge.persistence.repository.ReconciliationRunRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;

@Service
public class ReconciliationRunService {

    private final BankReconciliationPreviewService bankPreview;
    private final ThreeSourceReconciliationPreviewService threeSourcePreview;
    private final ReconciliationRunRepository repository;

    public ReconciliationRunService(
            BankReconciliationPreviewService bankPreview,
            ThreeSourceReconciliationPreviewService threeSourcePreview,
            ReconciliationRunRepository repository
    ) {
        this.bankPreview = bankPreview;
        this.threeSourcePreview = threeSourcePreview;
        this.repository = repository;
    }

    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public StoredReconciliationRun create(
            UUID tenantId,
            String createdBy,
            UUID settlementImportId,
            UUID bankImportId
    ) {
        validateCreator(createdBy);

        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(
                settlementImportId,
                "settlementImportId must not be null"
        );
        Objects.requireNonNull(
                bankImportId,
                "bankImportId must not be null"
        );

        BankReconciliationPreview report = bankPreview.preview(
                tenantId,
                settlementImportId,
                bankImportId
        );

        StoredReconciliationRun run = new StoredReconciliationRun(
                UUID.randomUUID(),
                "EXACT_SETTLEMENT_BANK_V1",
                1,
                createdBy,
                Instant.now().truncatedTo(ChronoUnit.MICROS),
                report
        );

        repository.save(tenantId, run);
        return run;
    }

    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public StoredReconciliationRun createThreeSource(
            UUID tenantId,
            String createdBy,
            UUID paymentImportId,
            UUID settlementImportId,
            UUID bankImportId
    ) {
        validateCreator(createdBy);

        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(
                paymentImportId,
                "paymentImportId must not be null"
        );
        Objects.requireNonNull(
                settlementImportId,
                "settlementImportId must not be null"
        );
        Objects.requireNonNull(
                bankImportId,
                "bankImportId must not be null"
        );

        ThreeSourceReconciliationPreview report =
                threeSourcePreview.preview(
                        tenantId,
                        paymentImportId,
                        settlementImportId,
                        bankImportId
                );

        StoredReconciliationRun run = new StoredReconciliationRun(
                UUID.randomUUID(),
                "EXACT_THREE_SOURCE_V1",
                2,
                createdBy,
                Instant.now().truncatedTo(ChronoUnit.MICROS),
                report
        );

        repository.save(tenantId, run);
        return run;
    }

    @Transactional(
            readOnly = true,
            isolation = Isolation.REPEATABLE_READ
    )
    public StoredReconciliationRun get(
            UUID tenantId,
            UUID runId
    ) {
        return repository.find(tenantId, runId)
                .orElseThrow(
                        () -> new ReconciliationRunNotFoundException(runId)
                );
    }

    private void validateCreator(String createdBy) {
        if (createdBy == null
                || createdBy.isBlank()
                || createdBy.length() > 255) {
            throw new IllegalArgumentException(
                    "A valid creator subject is required."
            );
        }
    }
}