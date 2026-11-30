-- Phase 3 Practice Core: Client KYC extensions, Engagement Tracker,
-- ICAI UDIN Registry, Encrypted Document Vault, and pgvector-ready Statutory RAG.

ALTER TABLE clients
    ADD COLUMN IF NOT EXISTS constitution VARCHAR(40),
    ADD COLUMN IF NOT EXISTS tan TEXT,
    ADD COLUMN IF NOT EXISTS cin_llpin VARCHAR(30),
    ADD COLUMN IF NOT EXISTS state_jurisdiction VARCHAR(60),
    ADD COLUMN IF NOT EXISTS authorized_signatory TEXT;

CREATE TABLE IF NOT EXISTS engagements (
    id BIGSERIAL PRIMARY KEY,
    client_id BIGINT NOT NULL REFERENCES clients(id),
    title VARCHAR(180) NOT NULL,
    practice_area VARCHAR(40) NOT NULL,
    fiscal_year VARCHAR(16) NOT NULL,
    assessment_year VARCHAR(16),
    status VARCHAR(30) NOT NULL DEFAULT 'NOT_STARTED',
    due_date DATE,
    assigned_to_id BIGINT NOT NULL REFERENCES users(id),
    partner_id BIGINT REFERENCES users(id),
    notes TEXT,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_engagements_assignee ON engagements (assigned_to_id);
CREATE INDEX IF NOT EXISTS idx_engagements_client ON engagements (client_id);

CREATE TABLE IF NOT EXISTS udin_records (
    id BIGSERIAL PRIMARY KEY,
    udin VARCHAR(18) NOT NULL UNIQUE,
    engagement_id BIGINT NOT NULL UNIQUE REFERENCES engagements(id),
    client_id BIGINT NOT NULL REFERENCES clients(id),
    partner_membership_no VARCHAR(6) NOT NULL,
    document_type VARCHAR(80) NOT NULL,
    document_description VARCHAR(300),
    generated_at_ist TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    signed_by_id BIGINT NOT NULL REFERENCES users(id),
    revoked BOOLEAN NOT NULL DEFAULT FALSE
);

CREATE TABLE IF NOT EXISTS vault_documents (
    id BIGSERIAL PRIMARY KEY,
    client_id BIGINT NOT NULL REFERENCES clients(id),
    engagement_id BIGINT REFERENCES engagements(id),
    original_filename VARCHAR(255) NOT NULL,
    content_type VARCHAR(120) NOT NULL,
    byte_size BIGINT NOT NULL,
    sha256_checksum VARCHAR(64) NOT NULL,
    storage_key VARCHAR(120) NOT NULL UNIQUE,
    uploaded_by_id BIGINT NOT NULL REFERENCES users(id),
    retention_until DATE NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_vault_docs_client ON vault_documents (client_id);
CREATE INDEX IF NOT EXISTS idx_vault_docs_engagement ON vault_documents (engagement_id);

CREATE TABLE IF NOT EXISTS statutory_knowledge_chunks (
    id BIGSERIAL PRIMARY KEY,
    slug VARCHAR(80) NOT NULL UNIQUE,
    category VARCHAR(60) NOT NULL,
    title VARCHAR(180) NOT NULL,
    content TEXT NOT NULL,
    embedding_json TEXT NOT NULL
);

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_available_extensions WHERE name = 'vector') THEN
        CREATE EXTENSION IF NOT EXISTS vector;
        ALTER TABLE statutory_knowledge_chunks ADD COLUMN IF NOT EXISTS embedding_vec vector(128);
    END IF;
END $$;

INSERT INTO statutory_knowledge_chunks (slug, category, title, content, embedding_json) VALUES
(
    'tax-audit-44ab',
    'income_tax',
    'Income Tax Audit u/s 44AB & Form 3CD',
    'Section 44AB mandates Tax Audit in Form 3CA/3CB and 3CD when business turnover exceeds Rs 1 crore (or Rs 10 crore if cash receipts and payments are within 5 percent) or gross professional receipts exceed Rs 50 lakh. Signing requires a valid 18-digit ICAI UDIN.',
    '[]'
),
(
    'record-retention-44aa',
    'governance',
    'Statutory Book & Workpaper Retention u/s 44AA',
    'Section 44AA of the Income Tax Act 1961 and Section 128 of the Companies Act 2013 require maintenance of books of account, audit workpapers, Form 26AS/AIS records, and tax filings for at least 8 years in the encrypted document vault.',
    '[]'
),
(
    'gst-monthly-gstr3b',
    'gst',
    'GSTR-3B Monthly Summary & GSTR-2B ITC Reconciliation',
    'Regular taxpayers must file GSTR-1 by the 11th and GSTR-3B by the 20th of each month via the GSTN portal. Late GSTR-3B filing attracts late fees starting at Rs 50 per day plus interest u/s 50.',
    '[]'
),
(
    'advance-tax-tranches',
    'income_tax',
    'Advance Tax Quarterly Installment Schedule',
    'Assessees with estimated tax liability exceeding Rs 10,000 must pay cumulative Advance Tax tranches: 15 percent by June 15, 45 percent by September 15, 75 percent by December 15, and 100 percent by March 15 to avoid Section 234B and 234C interest.',
    '[]'
),
(
    'mca-aoc4-mgt7',
    'company_llp',
    'MCA V3 Annual ROC Filings (AOC-4 & MGT-7)',
    'Companies incorporated in India must file annual financial statements (AOC-4) and annual returns (MGT-7 / MGT-7A) in October on the MCA V3 portal along with active Director KYC (DIR-3 KYC).',
    '[]'
),
(
    'icai-udin-mandate',
    'audit',
    'ICAI Unique Document Identification Number (UDIN)',
    'Every Tax Audit, Statutory Audit, and CA certificate must carry an 18-digit ICAI UDIN formatted as 2-digit year plus 6-digit CA membership number plus 10-character alphanumeric code before final client sign-off.',
    '[]'
),
(
    'regional-offices-ist',
    'offices',
    'Guwahati & Naharlagun Chambers (IST Hours)',
    'D Bhattarai & Co operates from Guwahati Central Chamber (Aditya Tower, GS Road, Assam 781005, Mon-Sat 10 AM to 7 PM IST) and Naharlagun Branch Office (Near Clock Tower, E-Sector, Arunachal Pradesh 791110, Mon-Sat 10 AM to 6:30 PM IST).',
    '[]'
);
