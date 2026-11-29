CREATE TABLE `calendar_member_invitations` (
    `id` BIGINT NOT NULL AUTO_INCREMENT,
    `calendar_id` BIGINT NOT NULL,
    `inviter_id` BIGINT NOT NULL,
    `invitee_id` BIGINT NOT NULL,
    `role` VARCHAR(20) NOT NULL,
    `status` VARCHAR(20) NOT NULL,
    `responded_at` DATETIME(6) DEFAULT NULL,
    `created_at` DATETIME(6) NOT NULL,
    `updated_at` DATETIME(6) NOT NULL,
    `pending_slot` TINYINT GENERATED ALWAYS AS (
        CASE WHEN `status` = 'PENDING' THEN 1 ELSE NULL END
    ) STORED,
    PRIMARY KEY (`id`),
    CONSTRAINT `fk_cmi_calendar` FOREIGN KEY (`calendar_id`) REFERENCES `calendars` (`id`),
    CONSTRAINT `fk_cmi_inviter` FOREIGN KEY (`inviter_id`) REFERENCES `users` (`id`),
    CONSTRAINT `fk_cmi_invitee` FOREIGN KEY (`invitee_id`) REFERENCES `users` (`id`),
    CONSTRAINT `chk_cmi_role` CHECK (`role` IN ('VIEWER', 'EDITOR')),
    CONSTRAINT `chk_cmi_status` CHECK (`status` IN ('PENDING', 'ACCEPTED', 'DECLINED')),
    CONSTRAINT `uk_cmi_pending` UNIQUE (`calendar_id`, `invitee_id`, `pending_slot`),
    KEY `idx_cmi_invitee_status` (`invitee_id`, `status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
