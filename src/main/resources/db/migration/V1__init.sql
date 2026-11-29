CREATE TABLE users (
    id BIGSERIAL PRIMARY KEY,
    username VARCHAR(80) NOT NULL UNIQUE,
    password_hash VARCHAR(255) NOT NULL,
    full_name VARCHAR(120) NOT NULL,
    role VARCHAR(30) NOT NULL,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE clients (
    id BIGSERIAL PRIMARY KEY,
    name VARCHAR(150) NOT NULL,
    pan VARCHAR(20),
    gstin VARCHAR(25),
    phone VARCHAR(25) NOT NULL,
    email VARCHAR(120),
    office_hub VARCHAR(40) NOT NULL DEFAULT 'guwahati',
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE compliance_rules (
    id VARCHAR(64) PRIMARY KEY,
    due_day INTEGER,
    due_month INTEGER,
    frequency VARCHAR(30) NOT NULL,
    tranches_json TEXT,
    fixed_title VARCHAR(150) NOT NULL,
    display_date VARCHAR(100) NOT NULL,
    description TEXT NOT NULL,
    penalty VARCHAR(120) NOT NULL,
    action_text VARCHAR(60) NOT NULL,
    practice_area VARCHAR(60) NOT NULL,
    icon VARCHAR(60) NOT NULL,
    sort_order INTEGER NOT NULL DEFAULT 0
);

CREATE TABLE consultations (
    id BIGSERIAL PRIMARY KEY,
    booking_id VARCHAR(32) NOT NULL UNIQUE,
    client_name VARCHAR(100) NOT NULL,
    client_phone VARCHAR(25) NOT NULL,
    practice_area VARCHAR(80) NOT NULL,
    office VARCHAR(80) NOT NULL,
    mode VARCHAR(60) NOT NULL,
    notes VARCHAR(800),
    whatsapp_url TEXT NOT NULL,
    status VARCHAR(30) NOT NULL DEFAULT 'NEW',
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE quick_callbacks (
    id VARCHAR(64) PRIMARY KEY,
    name VARCHAR(80) NOT NULL,
    phone VARCHAR(25) NOT NULL,
    topic VARCHAR(80) NOT NULL,
    is_priority BOOLEAN NOT NULL DEFAULT FALSE,
    status VARCHAR(30) NOT NULL DEFAULT 'queued',
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE tasks (
    id BIGSERIAL PRIMARY KEY,
    title VARCHAR(180) NOT NULL,
    description TEXT,
    status VARCHAR(30) NOT NULL DEFAULT 'PENDING',
    deadline DATE,
    client_id BIGINT NOT NULL REFERENCES clients(id),
    assigned_to_id BIGINT NOT NULL REFERENCES users(id),
    amount NUMERIC(12,2) NOT NULL DEFAULT 0.00,
    billing_status VARCHAR(30) NOT NULL DEFAULT 'UNBILLED',
    invoice_number VARCHAR(50),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE invoices (
    id BIGSERIAL PRIMARY KEY,
    invoice_number VARCHAR(50) NOT NULL UNIQUE,
    client_id BIGINT NOT NULL REFERENCES clients(id),
    task_id BIGINT REFERENCES tasks(id),
    issue_date DATE NOT NULL,
    due_date DATE,
    subtotal NUMERIC(12,2) NOT NULL,
    gst_rate NUMERIC(5,2) NOT NULL DEFAULT 18.00,
    gst_amount NUMERIC(12,2) NOT NULL,
    total_amount NUMERIC(12,2) NOT NULL,
    status VARCHAR(30) NOT NULL DEFAULT 'ISSUED',
    notes VARCHAR(500),
    created_by_id BIGINT REFERENCES users(id),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);

INSERT INTO compliance_rules (
    id, due_day, due_month, frequency, tranches_json, fixed_title,
    display_date, description, penalty, action_text, practice_area, icon, sort_order
) VALUES
(
    'gstr-3b',
    20,
    NULL,
    'monthly',
    NULL,
    'GSTR-3B Monthly Return',
    '20th Every Month',
    'Summary return of outward supplies & input tax credit (ITC) for regular taxpayers.',
    'Penalty: ₹50/day',
    'File Now',
    'gst',
    'receipt_long',
    1
),
(
    'advance-tax',
    NULL,
    NULL,
    'quarterly',
    '[{"month":5,"day":15,"name":"1st Tranche (15%)"},{"month":8,"day":15,"name":"2nd Tranche (45%)"},{"month":11,"day":15,"name":"3rd Tranche (75%)"},{"month":2,"day":15,"name":"4th Tranche (100%)"}]',
    'Advance Tax (Tranche)',
    '15th March / Dec / Sep / Jun',
    '100% of assessed tax liability for companies and individuals with tax > ₹10,000.',
    'Sec 234B/C Interest',
    'Calculate Tax',
    'income_tax',
    'payments',
    2
),
(
    'tds-challan',
    7,
    NULL,
    'monthly',
    NULL,
    'TDS / TCS Challan Deposit',
    '7th Every Month',
    'Deposit of tax deducted at source for salaries, contractor payments & rent.',
    'Challan 281',
    'Advisory',
    'income_tax',
    'account_balance',
    3
),
(
    'mca-filing',
    31,
    9,
    'annual',
    NULL,
    'MCA V3 Portal (AOC-4 / MGT-7)',
    'MCA V3 Portal',
    'Annual financial statement and solvency returns for companies & LLPs in India.',
    'Dir-3 KYC Active',
    'Assist Me',
    'company_llp',
    'domain',
    4
);
