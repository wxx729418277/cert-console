CREATE TABLE console_vault (
  id INT PRIMARY KEY,
  encrypted LONGBLOB NOT NULL
);
CREATE TABLE certificate_monitor (
  monitor_id VARCHAR(48) PRIMARY KEY,
  domain_name VARCHAR(253) NOT NULL UNIQUE,
  expires_at VARCHAR(40) NOT NULL,
  warning_days INT NOT NULL,
  online_check BOOLEAN NOT NULL,
  observed_expiry VARCHAR(40),
  checked_at VARCHAR(40),
  check_failed BOOLEAN NOT NULL
);
