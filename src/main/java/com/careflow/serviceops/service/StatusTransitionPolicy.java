package com.careflow.serviceops.service;

import com.careflow.serviceops.domain.WorkOrderStatus;
import com.careflow.serviceops.exception.BusinessRuleException;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.Set;

@Component
public class StatusTransitionPolicy {

    private static final Map<WorkOrderStatus, Set<WorkOrderStatus>> ALLOWED = Map.of(
            // ASSIGNED is deliberately absent: only the assignment command may move NEW -> ASSIGNED.
            WorkOrderStatus.NEW, Set.of(WorkOrderStatus.CANCELLED),
            WorkOrderStatus.ASSIGNED, Set.of(WorkOrderStatus.IN_PROGRESS, WorkOrderStatus.ON_HOLD, WorkOrderStatus.CANCELLED),
            WorkOrderStatus.IN_PROGRESS, Set.of(WorkOrderStatus.ON_HOLD, WorkOrderStatus.RESOLVED),
            WorkOrderStatus.ON_HOLD, Set.of(WorkOrderStatus.IN_PROGRESS, WorkOrderStatus.CANCELLED),
            WorkOrderStatus.RESOLVED, Set.of(),
            WorkOrderStatus.CANCELLED, Set.of()
    );

    /** Generic status path (PATCH /status). Never allowed to set ASSIGNED. */
    public void verify(WorkOrderStatus current, WorkOrderStatus target) {
        if (current == target) {
            throw new BusinessRuleException("Work order is already in status " + target + ".");
        }
        if (target == WorkOrderStatus.ASSIGNED) {
            throw new BusinessRuleException(
                    "Status cannot be set to ASSIGNED directly. Use the assignment command instead.");
        }
        if (!ALLOWED.getOrDefault(current, Set.of()).contains(target)) {
            throw new BusinessRuleException("Transition from " + current + " to " + target + " is not allowed.");
        }
    }

    /** Assignment command: allowed on any active order, never on a terminal one. */
    public void verifyAssignable(WorkOrderStatus current) {
        if (current == WorkOrderStatus.RESOLVED || current == WorkOrderStatus.CANCELLED) {
            throw new BusinessRuleException("Cannot assign a technician to a " + current + " work order.");
        }
    }
}
