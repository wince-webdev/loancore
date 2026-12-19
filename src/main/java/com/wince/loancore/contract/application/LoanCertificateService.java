package com.wince.loancore.contract.application;

import com.wince.loancore.loan.domain.Loan;
import com.wince.loancore.loan.domain.RepaymentInstallment;
import com.wince.loancore.shared.domain.ErrorCode;
import com.wince.loancore.shared.domain.LoanCoreException;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * Certificat de solde (RG-REP-06) : génération PDF + stockage. Partagé par la
 * clôture standard (remboursement complet) et le remboursement anticipé, pour
 * que le chemin du fichier servi par l'API soit toujours le même.
 */
@Service
public class LoanCertificateService {

    private final ContractPdfService pdf;
    private final Path contractsPath;

    public LoanCertificateService(ContractPdfService pdf,
                                  @Value("${loancore.storage.contracts-path:./storage/contracts}") String contractsPath) {
        this.pdf = pdf;
        this.contractsPath = Path.of(contractsPath);
    }

    public Path pathFor(Loan loan) {
        return contractsPath.resolve(loan.getId() + "-solde.pdf");
    }

    /** Génère et écrit le certificat ; échoue si le stockage est indisponible. */
    public Path issue(Loan loan, List<RepaymentInstallment> schedule) {
        byte[] bytes = pdf.generateBalanceCertificate(loan, schedule);
        Path target = pathFor(loan);
        try {
            Files.createDirectories(target.getParent());
            Files.write(target, bytes);
        } catch (IOException ex) {
            throw new LoanCoreException(ErrorCode.INTERNAL_ERROR,
                    "Stockage du certificat de solde impossible.");
        }
        return target;
    }
}
