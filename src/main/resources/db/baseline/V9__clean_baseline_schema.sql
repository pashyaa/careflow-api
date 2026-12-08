-- CFP-01: clean, fixture-free baseline for NON-LOCAL environments.
--
-- Produces exactly the schema that the legacy chain db/migration/V1..V9 produces,
-- but with NO demo organizations, users, sites, assets, technicians, work orders,
-- SLA policies or holidays. Only required reference data is inserted:
--   roles (4) and reason_codes (10).
--
-- Never put this location on the same Flyway path as db/migration: both define V9.
-- Table/column order and constraint names intentionally match the legacy chain so that
-- later schema migrations (db/schema, V10+) apply identically on both paths.

CREATE TABLE service_sites (
                               id UUID PRIMARY KEY,
                               site_code VARCHAR(30) NOT NULL,
                               name VARCHAR(120) NOT NULL,
                               customer_name VARCHAR(160) NOT NULL,
                               address_line_1 VARCHAR(180) NOT NULL,
                               city VARCHAR(80) NOT NULL,
                               state VARCHAR(80) NOT NULL,
                               postal_code VARCHAR(20) NOT NULL,
                               active BOOLEAN NOT NULL DEFAULT TRUE,
                               created_at TIMESTAMPTZ NOT NULL,
                               updated_at TIMESTAMPTZ NOT NULL
);

CREATE TABLE organizations (
                               id UUID PRIMARY KEY,
                               slug VARCHAR(60) NOT NULL UNIQUE,
                               name VARCHAR(160) NOT NULL,
                               active BOOLEAN NOT NULL DEFAULT TRUE,
                               created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

ALTER TABLE service_sites ADD COLUMN organization_id UUID NOT NULL;
ALTER TABLE service_sites ADD CONSTRAINT fk_service_sites_organization
    FOREIGN KEY (organization_id) REFERENCES organizations(id);
ALTER TABLE service_sites ADD CONSTRAINT uq_service_sites_org_site_code UNIQUE (organization_id, site_code);
CREATE INDEX idx_service_sites_organization ON service_sites(organization_id);
ALTER TABLE service_sites
    ADD COLUMN time_zone      VARCHAR(60) NOT NULL DEFAULT 'Asia/Kolkata',
    ADD COLUMN business_start TIME        NOT NULL DEFAULT '09:00',
    ADD COLUMN business_end   TIME        NOT NULL DEFAULT '18:00',
    ADD COLUMN business_days  VARCHAR(40) NOT NULL DEFAULT 'MON,TUE,WED,THU,FRI',
    ADD CONSTRAINT chk_service_sites_business_hours CHECK (business_start < business_end);

CREATE TABLE assets (
                        id UUID PRIMARY KEY,
                        asset_tag VARCHAR(40) NOT NULL,
                        name VARCHAR(140) NOT NULL,
                        category VARCHAR(80) NOT NULL,
                        manufacturer VARCHAR(100),
                        model VARCHAR(100),
                        serial_number VARCHAR(100),
                        status VARCHAR(30) NOT NULL,
                        site_id UUID NOT NULL REFERENCES service_sites(id),
                        created_at TIMESTAMPTZ NOT NULL,
                        updated_at TIMESTAMPTZ NOT NULL,
                        CONSTRAINT chk_asset_status CHECK (status IN ('OPERATIONAL', 'DEGRADED', 'OUT_OF_SERVICE', 'RETIRED'))
);
ALTER TABLE assets ADD COLUMN organization_id UUID NOT NULL;
ALTER TABLE assets ADD CONSTRAINT fk_assets_organization
    FOREIGN KEY (organization_id) REFERENCES organizations(id);
ALTER TABLE assets ADD CONSTRAINT uq_assets_org_asset_tag UNIQUE (organization_id, asset_tag);
CREATE INDEX idx_assets_organization ON assets(organization_id);
CREATE INDEX idx_assets_org_site ON assets(organization_id, site_id);

CREATE TABLE technicians (
                             id UUID PRIMARY KEY,
                             employee_code VARCHAR(30) NOT NULL,
                             full_name VARCHAR(120) NOT NULL,
                             email VARCHAR(160) NOT NULL,
                             primary_skill VARCHAR(100) NOT NULL,
                             active BOOLEAN NOT NULL DEFAULT TRUE,
                             created_at TIMESTAMPTZ NOT NULL,
                             updated_at TIMESTAMPTZ NOT NULL
);
ALTER TABLE technicians ADD COLUMN organization_id UUID NOT NULL;
ALTER TABLE technicians ADD CONSTRAINT fk_technicians_organization
    FOREIGN KEY (organization_id) REFERENCES organizations(id);
ALTER TABLE technicians ADD CONSTRAINT uq_technicians_org_employee_code UNIQUE (organization_id, employee_code);
ALTER TABLE technicians ADD CONSTRAINT uq_technicians_org_email UNIQUE (organization_id, email);
CREATE INDEX idx_technicians_organization ON technicians(organization_id);

CREATE TABLE roles (
                       id BIGSERIAL PRIMARY KEY,
                       name VARCHAR(100) NOT NULL UNIQUE
);

CREATE TABLE users (
                       id UUID PRIMARY KEY,
                       email VARCHAR(255) NOT NULL UNIQUE,
                       password VARCHAR(255) NOT NULL,
                       enabled BOOLEAN NOT NULL DEFAULT TRUE
);
ALTER TABLE users ADD COLUMN display_name VARCHAR(120) NOT NULL;
ALTER TABLE users ADD COLUMN organization_id UUID NOT NULL;
ALTER TABLE users ADD CONSTRAINT fk_users_organization
    FOREIGN KEY (organization_id) REFERENCES organizations(id);
CREATE INDEX idx_users_organization ON users(organization_id);

CREATE TABLE user_roles (
                            user_id UUID NOT NULL,
                            role_id BIGINT NOT NULL,
                            PRIMARY KEY (user_id, role_id),
                            CONSTRAINT fk_user_roles_user FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE,
                            CONSTRAINT fk_user_roles_role FOREIGN KEY (role_id) REFERENCES roles(id) ON DELETE CASCADE
);

-- Required reference data (same rows and order as V3).
INSERT INTO roles(name) VALUES
                            ('ROLE_ADMIN'),
                            ('ROLE_PLANNER'),
                            ('ROLE_TECHNICIAN'),
                            ('ROLE_CUSTOMER_VIEWER');

CREATE TABLE sla_policies (
                              id                  UUID PRIMARY KEY,
                              organization_id     UUID         NOT NULL REFERENCES organizations(id),
                              name                VARCHAR(120) NOT NULL,
                              site_id             UUID         REFERENCES service_sites(id),
                              category            VARCHAR(80),
                              priority            VARCHAR(20),
                              response_minutes    INTEGER      NOT NULL,
                              resolution_minutes  INTEGER      NOT NULL,
                              business_hours_only BOOLEAN      NOT NULL DEFAULT FALSE,
                              active              BOOLEAN      NOT NULL DEFAULT TRUE,
                              created_at          TIMESTAMPTZ  NOT NULL DEFAULT CURRENT_TIMESTAMP,
                              updated_at          TIMESTAMPTZ  NOT NULL DEFAULT CURRENT_TIMESTAMP,
                              CONSTRAINT chk_sla_policy_priority CHECK (priority IS NULL OR priority IN ('LOW', 'MEDIUM', 'HIGH', 'CRITICAL')),
                              CONSTRAINT chk_sla_policy_minutes CHECK (response_minutes > 0 AND resolution_minutes >= response_minutes)
);
CREATE INDEX idx_sla_policies_organization ON sla_policies(organization_id);
CREATE UNIQUE INDEX uq_sla_policies_active_scope ON sla_policies (
                                                                  organization_id,
                                                                  COALESCE(site_id, '00000000-0000-0000-0000-000000000000'::uuid),
                                                                  COALESCE(LOWER(category), ''),
                                                                  COALESCE(priority, '')
    ) WHERE active;

CREATE TABLE sla_holidays (
                              id              UUID PRIMARY KEY,
                              organization_id UUID         NOT NULL REFERENCES organizations(id),
                              site_id         UUID         REFERENCES service_sites(id),
                              holiday_date    DATE         NOT NULL,
                              name            VARCHAR(120) NOT NULL
);
CREATE INDEX idx_sla_holidays_org_date ON sla_holidays(organization_id, holiday_date);

CREATE TABLE work_orders (
                             id UUID PRIMARY KEY,
                             reference_number VARCHAR(40) NOT NULL,
                             title VARCHAR(180) NOT NULL,
                             description VARCHAR(4000) NOT NULL,
                             priority VARCHAR(20) NOT NULL,
                             status VARCHAR(30) NOT NULL,
                             site_id UUID NOT NULL REFERENCES service_sites(id),
                             asset_id UUID REFERENCES assets(id),
                             assigned_technician_id UUID REFERENCES technicians(id),
                             target_resolution_at TIMESTAMPTZ NOT NULL,
                             resolved_at TIMESTAMPTZ,
                             created_at TIMESTAMPTZ NOT NULL,
                             updated_at TIMESTAMPTZ NOT NULL,
                             version BIGINT NOT NULL DEFAULT 0,
                             CONSTRAINT chk_work_order_priority CHECK (priority IN ('LOW', 'MEDIUM', 'HIGH', 'CRITICAL')),
                             CONSTRAINT chk_work_order_status CHECK (status IN ('NEW', 'ASSIGNED', 'IN_PROGRESS', 'ON_HOLD', 'RESOLVED', 'CANCELLED'))
);
CREATE INDEX idx_work_orders_status ON work_orders(status);
CREATE INDEX idx_work_orders_target_resolution ON work_orders(target_resolution_at);
CREATE INDEX idx_work_orders_site ON work_orders(site_id);
CREATE INDEX idx_work_orders_technician ON work_orders(assigned_technician_id);
ALTER TABLE work_orders ADD COLUMN organization_id UUID NOT NULL;
ALTER TABLE work_orders ADD CONSTRAINT fk_work_orders_organization
    FOREIGN KEY (organization_id) REFERENCES organizations(id);
ALTER TABLE work_orders ADD CONSTRAINT uq_work_orders_org_reference_number UNIQUE (organization_id, reference_number);
CREATE INDEX idx_work_orders_organization ON work_orders(organization_id);
CREATE INDEX idx_work_orders_org_status ON work_orders(organization_id, status);
ALTER TABLE work_orders
    ADD COLUMN sla_policy_id           UUID REFERENCES sla_policies(id),
    ADD COLUMN sla_policy_name         VARCHAR(120),
    ADD COLUMN sla_policy_scope        VARCHAR(40),
    ADD COLUMN sla_response_minutes    INTEGER,
    ADD COLUMN sla_resolution_minutes  INTEGER,
    ADD COLUMN sla_business_hours_only BOOLEAN,
    ADD COLUMN sla_time_zone           VARCHAR(60),
    ADD COLUMN response_due_at         TIMESTAMPTZ,
    ADD COLUMN response_at_risk_at     TIMESTAMPTZ,
    ADD COLUMN resolution_at_risk_at   TIMESTAMPTZ,
    ADD COLUMN first_response_at       TIMESTAMPTZ;
CREATE INDEX idx_work_orders_org_sla ON work_orders(organization_id, status, target_resolution_at);

CREATE TABLE work_order_status_history (
                                           id UUID PRIMARY KEY,
                                           work_order_id UUID NOT NULL REFERENCES work_orders(id) ON DELETE CASCADE,
                                           from_status VARCHAR(30),
                                           to_status VARCHAR(30) NOT NULL,
                                           note VARCHAR(500),
                                           changed_at TIMESTAMPTZ NOT NULL
);
CREATE INDEX idx_work_order_history_order ON work_order_status_history(work_order_id, changed_at);
ALTER TABLE work_order_status_history ADD COLUMN changed_by_user_id UUID REFERENCES users(id) ON DELETE SET NULL;
ALTER TABLE work_order_status_history ADD COLUMN changed_by_display_name VARCHAR(120) NOT NULL;
CREATE INDEX idx_work_order_history_actor ON work_order_status_history(changed_by_user_id);
ALTER TABLE work_order_status_history ADD COLUMN organization_id UUID NOT NULL;
ALTER TABLE work_order_status_history ADD CONSTRAINT fk_history_organization
    FOREIGN KEY (organization_id) REFERENCES organizations(id);
CREATE INDEX idx_work_order_history_organization ON work_order_status_history(organization_id);

CREATE TABLE reason_codes (
                              id         UUID PRIMARY KEY DEFAULT gen_random_uuid(),
                              category   VARCHAR(20)  NOT NULL,
                              code       VARCHAR(40)  NOT NULL,
                              label      VARCHAR(120) NOT NULL,
                              sort_order INTEGER      NOT NULL DEFAULT 0,
                              active     BOOLEAN      NOT NULL DEFAULT TRUE,
                              CONSTRAINT chk_reason_codes_category CHECK (category IN ('RESOLUTION', 'CANCELLATION')),
                              CONSTRAINT uq_reason_codes_category_code UNIQUE (category, code)
);

-- Required reference data (same rows as V9).
INSERT INTO reason_codes (category, code, label, sort_order) VALUES
                                                                 ('RESOLUTION',   'FIXED',              'Fault repaired',          10),
                                                                 ('RESOLUTION',   'PART_REPLACED',      'Part replaced',           20),
                                                                 ('RESOLUTION',   'ADJUSTED',           'Adjusted / recalibrated', 30),
                                                                 ('RESOLUTION',   'NO_FAULT_FOUND',     'No fault found',          40),
                                                                 ('RESOLUTION',   'CUSTOMER_RESOLVED',  'Resolved by customer',    50),
                                                                 ('CANCELLATION', 'DUPLICATE',          'Duplicate work order',    10),
                                                                 ('CANCELLATION', 'RAISED_IN_ERROR',    'Raised in error',         20),
                                                                 ('CANCELLATION', 'CUSTOMER_CANCELLED', 'Cancelled by customer',   30),
                                                                 ('CANCELLATION', 'NO_LONGER_REQUIRED', 'No longer required',      40),
                                                                 ('CANCELLATION', 'OUT_OF_SCOPE',       'Out of contract scope',   50);

-- V9 also added work_order_status_history.reason_code / reason_label.
ALTER TABLE work_order_status_history ADD COLUMN reason_code  VARCHAR(40);
ALTER TABLE work_order_status_history ADD COLUMN reason_label VARCHAR(120);