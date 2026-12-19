CREATE TABLE IF NOT EXISTS bank_account (
    id UUID PRIMARY KEY,
    customer_id BIGINT NOT NULL,
    type VARCHAR(12) NOT NULL CHECK (type IN ('CURRENT', 'SAVINGS')),
    balance DECIMAL(14, 2) NOT NULL CHECK (balance >= 0),
    created_at DATE NOT NULL
);

CREATE TABLE IF NOT EXISTS bank_operation (
    id UUID PRIMARY KEY,
    account_id UUID NOT NULL REFERENCES bank_account(id),
    type VARCHAR(6) NOT NULL CHECK (type IN ('DEBIT','CREDIT')),
    amount DECIMAL(14,2) NOT NULL CHECK (amount>0),
    occurred_at TIMESTAMP WITH TIME ZONE NOT NULL,
    published BOOLEAN NOT NULL DEFAULT FALSE
);
CREATE INDEX IF NOT EXISTS pending_operations ON bank_operation(published, occurred_at);
