-- =====================================================================
-- V5: System tables (audit, attachments, notifications, import/export)
-- =====================================================================

-- Append-only audit trail. UPDATE/DELETE are blocked by trigger.
CREATE TABLE audit_logs (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id       UUID,
    organization_id UUID,
    company_id      UUID,
    store_id        UUID,
    actor_user_id   UUID,
    category        VARCHAR(30)  NOT NULL CHECK (category IN ('SECURITY', 'AUTH', 'CONFIGURATION', 'DATA', 'SYSTEM')),
    action          VARCHAR(100) NOT NULL,
    entity_type     VARCHAR(100),
    entity_id       UUID,
    outcome         VARCHAR(20)  NOT NULL DEFAULT 'SUCCESS' CHECK (outcome IN ('SUCCESS', 'DENIED', 'FAILURE')),
    before_data     JSONB,
    after_data      JSONB,
    details         JSONB,
    ip_address      VARCHAR(45),
    user_agent      VARCHAR(500),
    request_id      VARCHAR(64),
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX ix_audit_logs_org_created ON audit_logs (organization_id, created_at DESC);
CREATE INDEX ix_audit_logs_tenant_created ON audit_logs (tenant_id, created_at DESC);
CREATE INDEX ix_audit_logs_entity ON audit_logs (entity_type, entity_id);
CREATE INDEX ix_audit_logs_actor ON audit_logs (actor_user_id, created_at DESC);
CREATE INDEX ix_audit_logs_store ON audit_logs (store_id, created_at DESC) WHERE store_id IS NOT NULL;

CREATE FUNCTION fn_audit_logs_immutable() RETURNS trigger AS $$
BEGIN
    RAISE EXCEPTION 'audit_logs is append-only';
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_audit_logs_immutable
    BEFORE UPDATE OR DELETE ON audit_logs
    FOR EACH ROW EXECUTE FUNCTION fn_audit_logs_immutable();

CREATE TABLE attachments (
    id                UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id         UUID         NOT NULL REFERENCES tenants (id),
    organization_id   UUID,
    owner_entity_type VARCHAR(100),
    owner_entity_id   UUID,
    file_name         VARCHAR(255) NOT NULL,
    content_type      VARCHAR(150) NOT NULL,
    size_bytes        BIGINT       NOT NULL CHECK (size_bytes >= 0),
    storage_provider  VARCHAR(20)  NOT NULL CHECK (storage_provider IN ('LOCAL', 'S3')),
    storage_key       VARCHAR(500) NOT NULL,
    checksum_sha256   VARCHAR(64),
    created_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    created_by        UUID,
    deleted_at        TIMESTAMPTZ
);
CREATE INDEX ix_attachments_tenant ON attachments (tenant_id);
CREATE INDEX ix_attachments_owner ON attachments (owner_entity_type, owner_entity_id);

-- tenant_id NULL = platform template.
CREATE TABLE notification_templates (
    id         UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id  UUID REFERENCES tenants (id),
    code       VARCHAR(100) NOT NULL,
    channel    VARCHAR(20)  NOT NULL CHECK (channel IN ('IN_APP', 'EMAIL', 'SMS')),
    locale     VARCHAR(10)  NOT NULL DEFAULT 'en',
    subject    VARCHAR(300),
    body       TEXT         NOT NULL,
    is_active  BOOLEAN      NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ  NOT NULL DEFAULT now(),
    created_by UUID,
    updated_by UUID,
    version    BIGINT       NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX uq_notification_templates_platform ON notification_templates (code, channel, locale) WHERE tenant_id IS NULL;
CREATE UNIQUE INDEX uq_notification_templates_tenant ON notification_templates (tenant_id, code, channel, locale) WHERE tenant_id IS NOT NULL;

CREATE TABLE notifications (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id       UUID,
    organization_id UUID,
    user_id         UUID         NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    type            VARCHAR(50)  NOT NULL,
    severity        VARCHAR(20)  NOT NULL DEFAULT 'INFO' CHECK (severity IN ('INFO', 'SUCCESS', 'WARNING', 'ERROR')),
    title           VARCHAR(200) NOT NULL,
    message         VARCHAR(1000),
    link            VARCHAR(500),
    read_at         TIMESTAMPTZ,
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX ix_notifications_user ON notifications (user_id, created_at DESC);
CREATE INDEX ix_notifications_user_unread ON notifications (user_id) WHERE read_at IS NULL;

CREATE TABLE import_jobs (
    id                         UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id                  UUID        NOT NULL REFERENCES tenants (id),
    organization_id            UUID        NOT NULL,
    store_id                   UUID,
    job_type                   VARCHAR(50) NOT NULL,
    status                     VARCHAR(20) NOT NULL DEFAULT 'PENDING'
                               CHECK (status IN ('PENDING', 'RUNNING', 'COMPLETED', 'FAILED', 'CANCELLED')),
    source_attachment_id       UUID REFERENCES attachments (id),
    error_report_attachment_id UUID REFERENCES attachments (id),
    total_rows                 INTEGER,
    processed_rows             INTEGER     NOT NULL DEFAULT 0,
    success_rows               INTEGER     NOT NULL DEFAULT 0,
    error_rows                 INTEGER     NOT NULL DEFAULT 0,
    options                    JSONB,
    error_message              VARCHAR(1000),
    started_at                 TIMESTAMPTZ,
    completed_at               TIMESTAMPTZ,
    created_at                 TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_by                 UUID,
    version                    BIGINT      NOT NULL DEFAULT 0
);
CREATE INDEX ix_import_jobs_org ON import_jobs (organization_id, created_at DESC);

CREATE TABLE export_jobs (
    id                   UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id            UUID        NOT NULL REFERENCES tenants (id),
    organization_id      UUID        NOT NULL,
    store_id             UUID,
    job_type             VARCHAR(50) NOT NULL,
    format               VARCHAR(10) NOT NULL CHECK (format IN ('XLSX', 'CSV', 'PDF', 'JSON')),
    status               VARCHAR(20) NOT NULL DEFAULT 'PENDING'
                         CHECK (status IN ('PENDING', 'RUNNING', 'COMPLETED', 'FAILED', 'CANCELLED')),
    parameters           JSONB,
    result_attachment_id UUID REFERENCES attachments (id),
    error_message        VARCHAR(1000),
    started_at           TIMESTAMPTZ,
    completed_at         TIMESTAMPTZ,
    created_at           TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_by           UUID,
    version              BIGINT      NOT NULL DEFAULT 0
);
CREATE INDEX ix_export_jobs_org ON export_jobs (organization_id, created_at DESC);
