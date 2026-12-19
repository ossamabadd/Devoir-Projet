CREATE TABLE IF NOT EXISTS loan (
    reference UUID PRIMARY KEY,
    owner_id VARCHAR(100) NOT NULL,
    applicant VARCHAR(255) NOT NULL,
    amount DECIMAL(14,2) NOT NULL CHECK (amount > 0),
    months INT NOT NULL CHECK (months BETWEEN 1 AND 360),
    channel VARCHAR(10) NOT NULL CHECK (channel IN ('ANGULAR','TELEGRAM')),
    status VARCHAR(12) NOT NULL CHECK (status IN ('EN_ATTENTE','ACCEPTEE','REFUSEE')),
    submitted_at TIMESTAMP WITH TIME ZONE NOT NULL,
    decided_at TIMESTAMP WITH TIME ZONE,
    reason VARCHAR(500),
    advisor VARCHAR(255)
);
CREATE INDEX IF NOT EXISTS loans_by_owner ON loan(owner_id, submitted_at);
CREATE TABLE IF NOT EXISTS pairing (
    code UUID PRIMARY KEY,
    owner_id VARCHAR(100) UNIQUE NOT NULL,
    applicant VARCHAR(255) NOT NULL,
    expires_at TIMESTAMP WITH TIME ZONE NOT NULL
);
CREATE TABLE IF NOT EXISTS telegram_link (
    chat_id BIGINT PRIMARY KEY,
    binding UUID UNIQUE NOT NULL,
    owner_id VARCHAR(100) UNIQUE NOT NULL,
    applicant VARCHAR(255) NOT NULL
);
