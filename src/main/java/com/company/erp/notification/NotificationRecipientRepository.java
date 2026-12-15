package com.company.erp.notification;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface NotificationRecipientRepository extends JpaRepository<NotificationRecipient, UUID> {

    boolean existsByNotificationId(UUID notificationId);

    boolean existsByNotificationIdAndUserId(UUID notificationId, UUID userId);
}
