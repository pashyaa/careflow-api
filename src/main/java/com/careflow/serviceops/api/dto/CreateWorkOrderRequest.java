package com.careflow.serviceops.api.dto;

import com.careflow.serviceops.domain.Priority;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;

public record CreateWorkOrderRequest(
        @Schema(example = "Chiller pressure alarm during peak load") @NotBlank @Size(max = 180) String title,
        @Schema(example = "Pressure telemetry crossed the high threshold three times after 14:00.") @NotBlank @Size(max = 4000) String description,
        @NotNull Priority priority,
        @Schema(example = "10000000-0000-0000-0000-000000000001") @NotNull UUID siteId,
        @Schema(example = "20000000-0000-0000-0000-000000000001", nullable = true) UUID assetId
) { }