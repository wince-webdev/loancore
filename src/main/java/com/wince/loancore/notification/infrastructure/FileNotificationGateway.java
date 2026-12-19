package com.wince.loancore.notification.infrastructure;

import com.wince.loancore.notification.application.NotificationGateway;
import com.wince.loancore.notification.domain.OutboxEvent;
import com.wince.loancore.shared.domain.ErrorCode;
import com.wince.loancore.shared.domain.LoanCoreException;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Passerelle de notification simulée (RG-NTF-01) : chaque message est
 * journalisé et ajouté en append à un fichier (volume Docker en compose).
 * {@code synchronized} : plusieurs expéditeurs ne peuvent pas entrelacer
 * leurs lignes.
 */
@Component
public class FileNotificationGateway implements NotificationGateway {

    private static final Logger log = LoggerFactory.getLogger(FileNotificationGateway.class);

    private final Path file;

    public FileNotificationGateway(
            @Value("${loancore.storage.notifications-path:./storage/notifications/outbox.log}") String path) {
        this.file = Path.of(path);
    }

    @Override
    public synchronized void send(OutboxEvent event) {
        String line = event.getCreatedAt() + " | " + event.getEventType() + " | "
                + event.getPayload() + System.lineSeparator();
        try {
            Files.createDirectories(file.toAbsolutePath().getParent());
            Files.writeString(file, line, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException ex) {
            throw new LoanCoreException(ErrorCode.INTERNAL_ERROR,
                    "Passerelle de notification indisponible : " + ex.getMessage());
        }
        log.info("Notification [{}] {}", event.getEventType(), event.getPayload());
    }
}
