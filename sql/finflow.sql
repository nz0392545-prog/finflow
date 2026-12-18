-- FinFlow additions to ELADMIN. Execute after eladmin.sql, MySQL 8 / InnoDB.
-- Monetary amounts are integer fen. There is no external payment in this module.
CREATE TABLE IF NOT EXISTS ff_budget (
  dept_id BIGINT NOT NULL,
  period_key CHAR(7) NOT NULL,
  ceiling BIGINT NOT NULL,
  reserved BIGINT NOT NULL DEFAULT 0,
  spent BIGINT NOT NULL DEFAULT 0,
  revision BIGINT NOT NULL DEFAULT 1,
  closed_flag SMALLINT NOT NULL DEFAULT 0,
  PRIMARY KEY (dept_id,period_key),
  CONSTRAINT ff_balance CHECK (reserved >= 0 AND spent >= 0 AND ceiling >= reserved + spent)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS ff_claim (
  claim_id VARCHAR(36) PRIMARY KEY,
  dept_id BIGINT NOT NULL,
  period_key CHAR(7) NOT NULL,
  owner_id BIGINT NOT NULL,
  owner_name VARCHAR(255) NOT NULL,
  request_key VARCHAR(64) NOT NULL,
  invoice_no VARCHAR(32) NOT NULL,
  active_invoice VARCHAR(32) NULL,
  category VARCHAR(16) NOT NULL,
  amount BIGINT NOT NULL,
  units INT NOT NULL,
  expense_day CHAR(10) NOT NULL,
  purpose VARCHAR(180) NOT NULL,
  flag_note VARCHAR(240) NOT NULL,
  stage VARCHAR(16) NOT NULL,
  manager_id BIGINT,
  created_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  CONSTRAINT ff_positive CHECK (amount > 0 AND units > 0),
  CONSTRAINT ff_request UNIQUE (owner_id,request_key),
  CONSTRAINT ff_invoice UNIQUE (active_invoice),
  CONSTRAINT ff_period FOREIGN KEY (dept_id,period_key) REFERENCES ff_budget(dept_id,period_key),
  INDEX ff_queue (dept_id,period_key,stage,created_at),
  INDEX ff_my (owner_id,period_key,created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS ff_event (
  seq BIGINT AUTO_INCREMENT PRIMARY KEY,
  dept_id BIGINT NOT NULL,
  period_key CHAR(7) NOT NULL,
  claim_id VARCHAR(36),
  actor_id BIGINT NOT NULL,
  actor_name VARCHAR(255) NOT NULL,
  event_type VARCHAR(20) NOT NULL,
  memo VARCHAR(240) NOT NULL,
  delta_limit BIGINT NOT NULL,
  delta_reserved BIGINT NOT NULL,
  delta_spent BIGINT NOT NULL,
  occurred_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  CONSTRAINT ff_history FOREIGN KEY (claim_id) REFERENCES ff_claim(claim_id),
  INDEX ff_book (dept_id,period_key,seq),
  INDEX ff_timeline (claim_id,seq)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
