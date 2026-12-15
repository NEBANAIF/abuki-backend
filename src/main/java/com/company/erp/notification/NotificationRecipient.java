package com.company.erp.notification;

import com.company.erp.common.audit.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.util.UUID;

/**
 * "This notification is for this user." A notification that has recipients is shown only to them - wherever they work -
 * (for example the people holding a transfer permission in a branch, plus the admins); one without is shown to everyone
 * who can see its branch, as before. Unique per (notification, user).
 */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "notification_recipients")
public class NotificationRecipient extends BaseEntity {

    @Column(nullable = false)
    private UUID notificationId;

    @Column(nullable = false)
    private UUID userId;

    public NotificationRecipient(UUID notificationId, UUID userId) {
        this.notificationId = notificationId;
        this.userId = userId;
    }
}
