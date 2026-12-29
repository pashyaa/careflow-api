package com.careflow.serviceops.service;

import com.careflow.serviceops.api.dto.HistoryResponse;
import com.careflow.serviceops.api.dto.WorkOrderResponse;
import com.careflow.serviceops.domain.Asset;
import com.careflow.serviceops.domain.ServiceSite;
import com.careflow.serviceops.domain.Technician;
import com.careflow.serviceops.domain.WorkOrder;
import com.careflow.serviceops.domain.SlaState;
import java.time.OffsetDateTime;
import com.careflow.serviceops.domain.WorkOrderStatusHistory;
import org.springframework.stereotype.Component;

@Component
public class WorkOrderMapper {

    public WorkOrderResponse toResponse(WorkOrder workOrder) {
        return new WorkOrderResponse(
                workOrder.getId(),
                workOrder.getReferenceNumber(),
                workOrder.getTitle(),
                workOrder.getDescription(),
                workOrder.getPriority(),
                workOrder.getStatus(),
                toSite(workOrder.getSite()),
                toAsset(workOrder.getAsset()),
                toTechnician(workOrder.getAssignedTechnician()),
                workOrder.getTargetResolutionAt(),
                workOrder.getResolvedAt(),
                workOrder.getCreatedAt(),
                workOrder.getUpdatedAt(),
                workOrder.getVersion(),
                toSla(workOrder)
        );
    }

    private WorkOrderResponse.SlaView toSla(WorkOrder workOrder) {
        OffsetDateTime now = OffsetDateTime.now();
        SlaState response = SlaStatusEvaluator.response(workOrder, now);
        SlaState resolution = SlaStatusEvaluator.resolution(workOrder, now);
        return new WorkOrderResponse.SlaView(
                workOrder.getSlaPolicyId(), workOrder.getSlaPolicyName(), workOrder.getSlaPolicyScope(),
                workOrder.getSlaResponseMinutes(), workOrder.getSlaResolutionMinutes(),
                workOrder.getSlaBusinessHoursOnly(), workOrder.getSlaTimeZone(),
                workOrder.getResponseDueAt(), workOrder.getFirstResponseAt(), response,
                workOrder.getTargetResolutionAt(), workOrder.getResolvedAt(), resolution,
                SlaStatusEvaluator.overall(response, resolution)
        );
    }

    // NEW
    public HistoryResponse toHistoryResponse(WorkOrderStatusHistory history) {
        return new HistoryResponse(
                history.getId(), history.getFromStatus(), history.getToStatus(), history.getNote(),
                history.getReasonCode(), history.getReasonLabel(),
                history.getChangedByUserId(), history.getChangedByDisplayName(), history.getChangedAt(),
                history.getEventType(),
                history.getPreviousTechnicianId(), history.getPreviousTechnicianName(),
                history.getNextTechnicianId(), history.getNextTechnicianName()
        );
    }

    private WorkOrderResponse.SiteView toSite(ServiceSite site) {
        return new WorkOrderResponse.SiteView(
                site.getId(), site.getSiteCode(), site.getName(), site.getCustomerName(), site.getCity(),
                site.getTimeZone()
        );
    }

    private WorkOrderResponse.AssetView toAsset(Asset asset) {
        if (asset == null) return null;
        return new WorkOrderResponse.AssetView(
                asset.getId(), asset.getAssetTag(), asset.getName(), asset.getCategory(), asset.getStatus().name()
        );
    }

    private WorkOrderResponse.TechnicianView toTechnician(Technician technician) {
        if (technician == null) return null;
        return new WorkOrderResponse.TechnicianView(
                technician.getId(), technician.getEmployeeCode(), technician.getFullName(),
                technician.getEmail(), technician.getPrimarySkill()
        );
    }
}

