-- GST scheme per store: REGULAR (tax invoice), COMPOSITION (bill of supply, no tax collected)
-- or UNREGISTERED (cash memo, no GSTIN, no tax). Moves the category from the organization's
-- GST registration to the store, and snapshots it on every sales invoice.

ALTER TABLE stores
    ADD COLUMN gst_scheme VARCHAR(20) NOT NULL DEFAULT 'REGULAR'
        CHECK (gst_scheme IN ('REGULAR', 'COMPOSITION', 'UNREGISTERED'));

UPDATE stores s SET gst_scheme = 'COMPOSITION'
  FROM organization_gst_registrations g
 WHERE g.id = s.gst_registration_id AND g.registration_type = 'COMPOSITION';

UPDATE stores SET gst_scheme = 'UNREGISTERED' WHERE gst_registration_id IS NULL;

ALTER TABLE sales_invoices
    ADD COLUMN gst_scheme VARCHAR(20) NOT NULL DEFAULT 'REGULAR'
        CHECK (gst_scheme IN ('REGULAR', 'COMPOSITION', 'UNREGISTERED'));

ALTER TABLE organization_gst_registrations DROP COLUMN registration_type;
