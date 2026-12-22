package com.careflow.serviceops.api;

import com.careflow.serviceops.api.dto.*;
import com.careflow.serviceops.domain.Priority;
import com.careflow.serviceops.domain.WorkOrderStatus;
import com.careflow.serviceops.service.WorkOrderService;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.http.HttpHeaders;
import java.net.URI;
import java.util.List;
import java.util.UUID;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;

@Tag(name = "Work orders")
@RestController
@RequestMapping("/api/v1/work-orders")
public class WorkOrderController {

    private final WorkOrderService service;

    public WorkOrderController(WorkOrderService service) {
        this.service = service;
    }


    @PreAuthorize("hasAnyRole('PLANNER', 'ADMIN')")
    @PostMapping
    @Operation(summary = "Raise a work order",
            description = "Planner/Admin. The SLA policy and deadlines are chosen by the server; do not send a deadline.")
    @ApiResponse(responseCode = "201", description = "Created; Location header points at the new work order")
    @ApiResponse(responseCode = "400", description = "Validation or malformed request (Problem Details)")
    @ApiResponse(responseCode = "404", description = "Site or asset not found in your organization")
    @ApiResponse(responseCode = "409", description = "Asset/site mismatch, retired asset, or no matching SLA policy")
    public ResponseEntity<WorkOrderResponse> create(@Valid @RequestBody CreateWorkOrderRequest request) {
        WorkOrderResponse created = service.create(request);
        return ResponseEntity.created(URI.create("/api/v1/work-orders/" + created.id())).body(created);
    }


    @PreAuthorize("isAuthenticated()")
    @GetMapping
    @Operation(summary = "Search, filter, page and sort work orders",
            description = "page is zero-based; size is clamped to 1-100; sortBy is allow-listed.")
    @ApiResponse(responseCode = "400", description = "Bad enum/UUID filter, unsupported sortBy or direction")
    public PageResponse<WorkOrderResponse> findAll(
            @RequestParam(required = false) String query,
            @RequestParam(required = false) WorkOrderStatus status,
            @RequestParam(required = false) Priority priority,
            @RequestParam(required = false) UUID siteId,
            @RequestParam(required = false) UUID technicianId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(defaultValue = "createdAt") String sortBy,
            @RequestParam(defaultValue = "DESC") String direction) {
        return service.findAll(query, status, priority, siteId, technicianId, page, size, sortBy, direction);
    }


    @PreAuthorize("isAuthenticated()")
    @GetMapping("/{id}")
    @Operation(summary = "Read one work order, with live SLA state",
            description = "Returns an ETag header holding the version; send it back as If-Match on PATCH.")
    @ApiResponse(responseCode = "404", description = "Not found, or belongs to another organization")

    public ResponseEntity<WorkOrderResponse> findById(@PathVariable UUID id) {
        return withEtag(service.findById(id));
    }


    @PreAuthorize("hasAnyRole('PLANNER', 'ADMIN')")
    @PatchMapping("/{id}/assignment")
    @Operation(summary = "Assign or reassign an active technician",
            description = "Requires If-Match. A NEW work order becomes ASSIGNED.")
    @ApiResponse(responseCode = "400", description = "Invalid body or malformed If-Match")
    @ApiResponse(responseCode = "404", description = "Work order or technician not found")
    @ApiResponse(responseCode = "409", description = "VERSION_CONFLICT (stale If-Match) or order is RESOLVED/CANCELLED")
    @ApiResponse(responseCode = "428", description = "If-Match header missing")
    public ResponseEntity<WorkOrderResponse> assign(
            @PathVariable UUID id,
            @Parameter(description = "Work order version, e.g. \"3\"", example = "\"3\"")
            @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) String ifMatch,
            @Valid @RequestBody AssignTechnicianRequest request) {
        return withEtag(service.assign(id, request, IfMatchParser.parse(ifMatch)));
    }


    @PreAuthorize("hasAnyRole('PLANNER', 'TECHNICIAN', 'ADMIN')")
    @PatchMapping("/{id}/status")
    @Operation(summary = "Apply a status transition",
            description = "Requires If-Match. RESOLVED and CANCELLED also need reasonCode and a note of at least 10 characters.")
    @ApiResponse(responseCode = "400", description = "Validation errors incl. reasonCode/note (errors map) or malformed If-Match")
    @ApiResponse(responseCode = "404", description = "Work order not found")
    @ApiResponse(responseCode = "409", description = "VERSION_CONFLICT, illegal transition, or no technician assigned")
    @ApiResponse(responseCode = "428", description = "If-Match header missing")
    public ResponseEntity<WorkOrderResponse> transition(
            @PathVariable UUID id,
            @Parameter(description = "Work order version, e.g. \"3\"", example = "\"3\"")
            @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) String ifMatch,
            @Valid @RequestBody StatusTransitionRequest request) {
        return withEtag(service.transition(id, request, IfMatchParser.parse(ifMatch)));
    }

    private ResponseEntity<WorkOrderResponse> withEtag(WorkOrderResponse body) {
        // Spring wraps the value in quotes -> ETag: "3"
        return ResponseEntity.ok().eTag(String.valueOf(body.version())).body(body);
    }


    @PreAuthorize("isAuthenticated()")
    @GetMapping("/{id}/history")
    @Operation(summary = "Status audit trail, oldest first",
            description = "Actor fields are set by the server from the authenticated user.")
    public List<HistoryResponse> history(@PathVariable UUID id) {
        return service.history(id);
    }
}