package com.wince.loancore.notification.application;

import com.wince.loancore.notification.domain.OutboxEvent;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * Passerelle simulée : append d'une ligne JSON dans {@code notifications-path}.
 * Le champ {@code failMode} reproduit une panne de passerelle pour les tests
 * (CA-NTF-01) : tant qu'il est actif, {@link #send} lève une exception et
 * l'événement reste PENDING en attente de rejeu.
 */
@Service
public class FileNotificationGateway implements NotificationGateway {

    private static final Logger log = LoggerFactory.getLogger(FileNotificationGateway.class);

    private final Path notificationsPath;

    /** Panning simulée (tests CA-NTF-01) — volatile pour visibilité inter-threads. */
    public volatile boolean failMode;

    public FileNotificationGateway(
            @Value("${loancore.storage.notifications-path}") String notificationsPath) {
        this.notificationsPath = Path.of(notificationsPath);
    }

    @Override
    public void send(OutboxEvent event) {
        if (failMode) {
            throw new NotificationSendException(
                    "Passerelle de notification indisponible (panne simulée).", null);
        }
        String line = "{\"eventId\":\"" + event.getId()
                + "\",\"eventType\":\"" + event.getEventType()
                + "\",\"aggregateType\":\"" + event.getAggregateType()
                + "\",\"aggregateId\":\"" + event.getAggregateId()
                + "\",\"payload\":" + event.getPayload() + "}\n";
        try {
            if (notificationsPath.getParent() != null) {
                Files.createDirectories(notificationsPath.getParent());
            }
            Files.writeString(notificationsPath, line, StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            log.info("Notification émise : {} ({})", event.getEventType(), event.getId());
        } catch (IOException ex) {
            throw new NotificationSendException(
                    "Écriture de la notification impossible : " + ex.getMessage(), ex);
        }
    }
}
