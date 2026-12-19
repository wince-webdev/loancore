package com.wince.loancore.shared.infrastructure;

import java.util.UUID;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;
import org.springframework.stereotype.Component;

/**
 * Verrous applicatifs par prêt (striped locks, mémoire bornée).
 *
 * <p>Complément du verrou pessimiste SQL : la transaction courte sérialise
 * l'écriture, ce verrou sérialise <em>l'orchestration complète</em> d'un
 * remboursement (planification → appel FinCore hors transaction → écriture),
 * pour qu'un second paiement ne se planifie pas sur un état que le premier
 * n'a pas encore appliqué (RG-REP-07/08, RG-INT-04).</p>
 *
 * <p>Limite assumée : verrou JVM, donc par instance. En déploiement
 * multi-nœuds, le verrou pessimiste reste la garantie d'intégrité ; le plan
 * de paiement est alors revalidé avant application.</p>
 */
@Component
public class LoanLockRegistry {

    private static final int STRIPES = 64;

    private final Lock[] locks = new Lock[STRIPES];

    public LoanLockRegistry() {
        for (int i = 0; i < STRIPES; i++) {
            locks[i] = new ReentrantLock();
        }
    }

    /** Verrou (réentrant) associé au prêt ; à libérer dans un {@code finally}. */
    public Lock lockFor(UUID loanId) {
        return locks[Math.floorMod(loanId.hashCode(), STRIPES)];
    }
}
