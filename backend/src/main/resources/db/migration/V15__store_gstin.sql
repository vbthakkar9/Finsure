-- GSTIN moves from the organization to the store. Each store carries its own GSTIN (any PAN, any
-- number of stores per state or per GSTIN) and the legal name printed on its bills. The
-- organization's GST registrations are removed.

ALTER TABLE stores
    ADD COLUMN gstin VARCHAR(15)
        CHECK (gstin IS NULL OR gstin ~ '^[0-9]{2}[A-Z]{5}[0-9]{4}[A-Z][1-9A-Z]Z[0-9A-Z]$'),
    ADD COLUMN gst_legal_name VARCHAR(200);

UPDATE stores s
   SET gstin = g.gstin, gst_legal_name = g.legal_name, state_code = g.state_code
  FROM organization_gst_registrations g
 WHERE g.id = s.gst_registration_id;

UPDATE stores SET gst_scheme = 'UNREGISTERED' WHERE gstin IS NULL;
UPDATE stores SET gst_legal_name = NULL WHERE gstin IS NULL;

ALTER TABLE stores
    ADD CONSTRAINT ck_stores_gstin_scheme CHECK ((gst_scheme = 'UNREGISTERED') = (gstin IS NULL)),
    ADD CONSTRAINT ck_stores_gstin_state CHECK (gstin IS NULL OR state_code = substring(gstin FROM 1 FOR 2));

-- Invoice series scoped to a GST registration are now keyed by a UUID derived from the GSTIN,
-- identical to Java's UUID.nameUUIDFromBytes(gstin) (MD5, version 3).
UPDATE number_sequences n
   SET scope_id = (
        SELECT overlay(overlay(h PLACING '3' FROM 13 FOR 1)
                       PLACING substr('89ab', ((('x' || substr(h, 17, 1))::bit(4)::int) & 3) + 1, 1) FROM 17 FOR 1)::uuid
          FROM (SELECT md5(g.gstin) AS h FROM organization_gst_registrations g WHERE g.id = n.scope_id) x)
 WHERE n.scope_type = 'GST_REGISTRATION'
   AND EXISTS (SELECT 1 FROM organization_gst_registrations g WHERE g.id = n.scope_id);

ALTER TABLE stores DROP CONSTRAINT fk_stores_gst_reg;
ALTER TABLE stores DROP COLUMN gst_registration_id;
DROP TABLE organization_gst_registrations;
