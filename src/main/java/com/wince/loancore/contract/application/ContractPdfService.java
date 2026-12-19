package com.wince.loancore.contract.application;

import com.lowagie.text.Document;
import com.lowagie.text.DocumentException;
import com.lowagie.text.Element;
import com.lowagie.text.Font;
import com.lowagie.text.Paragraph;
import com.lowagie.text.pdf.PdfWriter;
import com.wince.loancore.loan.domain.Loan;
import com.wince.loancore.product.domain.Product;
import com.wince.loancore.simulation.domain.SimulationResponse;
import com.wince.loancore.shared.domain.ErrorCode;
import com.wince.loancore.shared.domain.LoanCoreException;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.time.format.DateTimeFormatter;
import java.util.HexFormat;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import org.springframework.stereotype.Service;

/**
 * Génération du contrat de prêt en PDF (RG-CTR-01, OpenPDF) :
 * conditions figées + échéancier prévisionnel complet. L'empreinte
 * SHA-256 du PDF est stockée sur le prêt et fait foi en cas de litige.
 */
@Service
public class ContractPdfService {

    private static final Font TITLE = new Font(Font.HELVETICA, 16, Font.BOLD);
    private static final Font HEADING = new Font(Font.HELVETICA, 12, Font.BOLD);
    private static final Font BODY = new Font(Font.HELVETICA, 10, Font.NORMAL);
    private static final DateTimeFormatter DATE_FR = DateTimeFormatter.ofPattern("dd/MM/yyyy");

    /** Génère le PDF et retourne le contenu (l'appelant calcule/stocke le hash). */
    public byte[] generate(Loan loan, Product product, SimulationResponse simulation) {
        try (ByteArrayOutputStream out = new ByteArrayOutputStream();
             Document doc = new Document()) {
            PdfWriter.getInstance(doc, out);
            doc.open();
            doc.add(new Paragraph("CONTRAT DE PRET N° " + loan.getLoanNumber(), TITLE));
            doc.add(new Paragraph("Emis le " + DATE_FR.format(loan.getCreatedAt() == null
                    ? java.time.LocalDate.now() : loan.getCreatedAt().atZone(java.time.ZoneId.systemDefault()).toLocalDate()), BODY));
            doc.add(ParagraphsSpacer());
            doc.add(new Paragraph("Conditions du pret", HEADING));
            doc.add(body("Produit : " + product.getCode() + " - " + product.getName()));
            doc.add(body("Montant principal : " + money(loan.getPrincipal()) + " " + loan.getCurrency()));
            doc.add(body("Duree : " + loan.getTermMonths() + " mois (dont differé : "
                    + loan.getGracePeriodMonths() + " mois)"));
            doc.add(body("Taux nominal annuel : " + pct(loan.getAnnualNominalRate())));
            doc.add(body("TEG (taux effectif global) : " + pct(loan.getTeg())));
            doc.add(body("Frais de dossier : " + money(loan.getFeeAmount()) + " " + loan.getCurrency()
                    + " (deductibles du montant verse au debit)"));
            doc.add(body("Assurance mensuelle : " + money(loan.getInsuranceMonthly()) + " " + loan.getCurrency()));
            doc.add(body("Compte de versement : " + loan.getDisbursementAccountId()));
            doc.add(body("Compte de remboursement : " + loan.getRepaymentAccountId()));
            doc.add(ParagraphsSpacer());
            doc.add(new Paragraph("Echeancier previsionnel", HEADING));
            for (var i : simulation.schedule()) {
                doc.add(body(String.format("%2d | %s | capital %s | interets %s | assurance %s | total %s",
                        i.number(), DATE_FR.format(i.dueDate()),
                        money(i.principalDue()), money(i.interestDue()),
                        money(i.insuranceDue()), money(i.totalDue()))));
            }
            doc.add(ParagraphsSpacer());
            doc.add(body("Cout total du credit : " + money(simulation.totalCost()) + " " + loan.getCurrency()));
            doc.add(body("Montant total a rembourser : " + money(simulation.totalRepayable()) + " " + loan.getCurrency()));
            doc.add(ParagraphsSpacer());
            doc.add(body("Le present contrat est valable 7 jours. La signature de l'emprunteur "
                    + "vaut acceptation des conditions ci-dessus."));
            doc.close();
            return out.toByteArray();
        } catch (DocumentException | java.io.IOException ex) {
            throw new LoanCoreException(ErrorCode.INTERNAL_ERROR,
                    "Generation du contrat PDF impossible : " + ex.getMessage());
        }
    }

    /**
     * Certificat de solde (RG-REP-06) émis à la clôture : atteste que toutes
     * les échéances sont soldées et que le solde restant dû est nul.
     */
    public byte[] generateBalanceCertificate(Loan loan,
                                             java.util.List<com.wince.loancore.loan.domain.RepaymentInstallment> installments) {
        BigDecimal principalPaid = BigDecimal.ZERO;
        BigDecimal interestPaid = BigDecimal.ZERO;
        BigDecimal insurancePaid = BigDecimal.ZERO;
        BigDecimal penaltyPaid = BigDecimal.ZERO;
        for (var i : installments) {
            principalPaid = principalPaid.add(i.getPrincipalPaid());
            interestPaid = interestPaid.add(i.getInterestPaid());
            insurancePaid = insurancePaid.add(i.getInsurancePaid());
            penaltyPaid = penaltyPaid.add(i.getPenaltyPaid());
        }
        BigDecimal totalPaid = principalPaid.add(interestPaid).add(insurancePaid).add(penaltyPaid);
        try (ByteArrayOutputStream out = new ByteArrayOutputStream();
             Document doc = new Document()) {
            PdfWriter.getInstance(doc, out);
            doc.open();
            doc.add(new Paragraph("CERTIFICAT DE SOLDE", TITLE));
            doc.add(new Paragraph("Pret n° " + loan.getLoanNumber(), HEADING));
            doc.add(ParagraphsSpacer());
            doc.add(body("Client : " + loan.getCustomerId()));
            doc.add(body("Montant principal : " + money(loan.getPrincipal()) + " " + loan.getCurrency()));
            doc.add(body("Date de decaissement : " + date(loan.getDisbursedAt())));
            doc.add(body("Date de cloture : " + date(loan.getClosedAt())));
            doc.add(ParagraphsSpacer());
            doc.add(new Paragraph("Detail des remboursements", HEADING));
            doc.add(body("Capital rembourse : " + money(principalPaid)));
            doc.add(body("Interets payes : " + money(interestPaid)));
            doc.add(body("Assurance payee : " + money(insurancePaid)));
            doc.add(body("Penalites payees : " + money(penaltyPaid)));
            doc.add(body("Total rembourse : " + money(totalPaid) + " " + loan.getCurrency()));
            doc.add(ParagraphsSpacer());
            doc.add(body("Solde restant du : 0 " + loan.getCurrency()));
            doc.add(body("Le present certificat atteste que le pret reference ci-dessus "
                    + "est integralement rembourse et cloture."));
            doc.close();
            return out.toByteArray();
        } catch (DocumentException | java.io.IOException ex) {
            throw new LoanCoreException(ErrorCode.INTERNAL_ERROR,
                    "Generation du certificat de solde impossible : " + ex.getMessage());
        }
    }

    private static String date(java.time.Instant instant) {
        return instant == null ? "-" : DATE_FR.format(
                instant.atZone(java.time.ZoneId.systemDefault()).toLocalDate());
    }

    public static String sha256Hex(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 indisponible", ex);
        }
    }

    private Paragraph body(String text) {
        return new Paragraph(text, BODY);
    }

    private Paragraph ParagraphsSpacer() {
        Paragraph p = new Paragraph(" ", BODY);
        p.setSpacingBefore(6);
        return p;
    }

    private static String money(BigDecimal v) {
        return v == null ? "-" : v.toPlainString();
    }

    private static String pct(BigDecimal fraction) {
        return fraction == null ? "-"
                : fraction.movePointRight(2).setScale(2, java.math.RoundingMode.HALF_UP).toPlainString() + " %";
    }
}
