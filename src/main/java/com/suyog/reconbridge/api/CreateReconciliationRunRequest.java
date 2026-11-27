package com.suyog.reconbridge.api;

import jakarta.validation.constraints.NotNull;

import java.util.UUID;

public record CreateReconciliationRunRequest(
        @NotNull UUID settlementImportId,
        @NotNull UUID bankImportId,
        UUID paymentImportId
) {

    public CreateReconciliationRunRequest(
            UUID settlementImportId,
            UUID bankImportId
    ) {
        this(settlementImportId, bankImportId, null);
    }
}