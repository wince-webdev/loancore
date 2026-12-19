package com.wince.loancore.notification.application;

import com.wince.loancore.notification.domain.OutboxEvent;

/** Passerelle de notifications sortantes (RG-NTF-01) — simulée en démo. */
public interface NotificationGateway {

    /**
     * Émet un événement vers la passerelle.
     *
     * @throws NotificationSendException si la passerelle est indisponible
     *         (l'événement reste PENDING et sera rejoué).
     */
    void send(OutboxEvent event);

    /** Échec d'envoi vers la passerelle — n'affecte jamais la transaction métier. */
    class NotificationSendException extends RuntimeException {
        public NotificationSendException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
