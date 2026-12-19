package com.wince.loancore.application.application;

import com.wince.loancore.application.domain.LoanApplication;
import com.wince.loancore.product.domain.Product;
import java.util.UUID;

/**
 * Port de création du prêt à l'approbation (RG-CTR-01) : implémenté par
 * le module loan en L5. Appelé dans la transaction de décision.
 */
public interface LoanOriginationPort {

    /** Crée le prêt CONTRACT_ISSUED et son contrat PDF pour une demande approuvée. */
    UUID createFromApproval(LoanApplication application, Product product);
}
