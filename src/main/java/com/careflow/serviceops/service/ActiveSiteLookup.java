package com.careflow.serviceops.service;

import com.careflow.serviceops.domain.ServiceSite;
import com.careflow.serviceops.exception.ResourceNotFoundException;
import com.careflow.serviceops.repository.ServiceSiteRepository;

import java.util.UUID;

/**
 * BUG-306: the single "active tenant-site" lookup contract.
 *
 * A site is usable only if it exists, belongs to the caller's organization AND is active.
 * Missing, foreign-tenant and inactive sites all fail the same way: ResourceNotFoundException
 * with the same message, which ApiExceptionHandler renders as an identical 404, so callers
 * cannot tell the three cases apart.
 */
public final class ActiveSiteLookup {

    private ActiveSiteLookup() {
    }

    public static ServiceSite require(ServiceSiteRepository siteRepository, UUID siteId, UUID organizationId) {
        return siteRepository.findByIdAndOrganizationId(siteId, organizationId)
                .filter(ServiceSite::isActive)
                .orElseThrow(() -> new ResourceNotFoundException("Active service site not found: " + siteId));
    }
}