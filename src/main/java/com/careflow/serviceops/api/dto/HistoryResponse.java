package com.careflow.serviceops.api.dto;

import com.careflow.serviceops.domain.WorkOrderStatus;

import java.time.OffsetDateTime;
import java.util.UUID;
import com.careflow.serviceops.domain.HistoryEventType;

public record HistoryResponse(
        UUID id,
        WorkOrderStatus fromStatus,
        WorkOrderStatus toStatus,
        String note,
        String reasonCode,
        String reasonLabel,
        UUID changedByUserId,
        String changedByDisplayName,
        OffsetDateTime changedAt,
        HistoryEventType eventType,
        UUID previousTechnicianId,
        String previousTechnicianName,
        UUID nextTechnicianId,
        String nextTechnicianName
) {
}