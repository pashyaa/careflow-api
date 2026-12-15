package com.careflow.serviceops.service;

import com.careflow.serviceops.domain.WorkOrderStatus;
import com.careflow.serviceops.exception.BusinessRuleException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class StatusTransitionPolicyTest {

    private final StatusTransitionPolicy policy = new StatusTransitionPolicy();

    @Test
    void allowsExpectedOperationalTransition() {
        assertThatCode(() -> policy.verify(WorkOrderStatus.ASSIGNED, WorkOrderStatus.IN_PROGRESS))
                .doesNotThrowAnyException();
    }

    @Test
    void rejectsSkippingDirectlyFromNewToResolved() {
        assertThatThrownBy(() -> policy.verify(WorkOrderStatus.NEW, WorkOrderStatus.RESOLVED))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("not allowed");
    }
    @Test
    void rejectsDirectNewToAssignedOnTheGenericStatusPath() {
        assertThatThrownBy(() -> policy.verify(WorkOrderStatus.NEW, WorkOrderStatus.ASSIGNED))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("assignment command");
    }

    @ParameterizedTest
    @EnumSource(value = WorkOrderStatus.class, names = {"RESOLVED", "CANCELLED"})
    void assignmentIsRejectedForTerminalStatuses(WorkOrderStatus terminal) {
        assertThatThrownBy(() -> policy.verifyAssignable(terminal))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("Cannot assign");
    }

    @ParameterizedTest
    @EnumSource(value = WorkOrderStatus.class, names = {"NEW", "ASSIGNED", "IN_PROGRESS", "ON_HOLD"})
    void assignmentIsAllowedForActiveStatuses(WorkOrderStatus active) {
        assertThatCode(() -> policy.verifyAssignable(active)).doesNotThrowAnyException();
    }

    @Test
    void rejectsTransitionToCurrentStatus() {
        assertThatThrownBy(() -> policy.verify(WorkOrderStatus.ON_HOLD, WorkOrderStatus.ON_HOLD))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("already");
    }
}

