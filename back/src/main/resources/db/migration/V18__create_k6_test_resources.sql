CREATE TABLE k6_test_run_resources (
                                       id BIGINT NOT NULL AUTO_INCREMENT,
                                       test_run_id VARCHAR(36) NOT NULL,
                                       resource_type VARCHAR(30) NOT NULL,
                                       resource_id VARCHAR(100) NOT NULL,
                                       created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),

                                       PRIMARY KEY (id),

                                       CONSTRAINT uk_k6_test_run_resource
                                           UNIQUE (test_run_id, resource_type, resource_id),

                                       INDEX idx_k6_test_run_id (test_run_id)
) ENGINE=InnoDB
  DEFAULT CHARSET=utf8mb4
  COLLATE=utf8mb4_unicode_ci;