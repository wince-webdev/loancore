package com.wince.loancore.loan.api;

import com.wince.loancore.contract.application.LoanCertificateService;
import com.wince.loancore.disbursement.application.DisbursementService;
import com.wince.loancore.loan.application.LoanService;
import com.wince.loancore.repayment.application.RepaymentService;
import com.wince.loancore.loan.domain.Loan;
import com.wince.loancore.loan.domain.LoanStatus;
import com.wince.loancore.product.domain.Product;
import com.wince.loancore.product.infrastructure.ProductRepository;
import com.wince.loancore.shared.api.Actor;
import com.wince.loancore.shared.domain.ErrorCode;
import com.wince.loancore.shared.domain.LoanCoreException;
import com.wince.loancore.simulation.domain.Installment;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.constraints.NotBlank;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * API prêts (catalogue §9.1, phase L5) : consultation, échéancier,
 * contrat PDF, signature + décaissement, relance manuelle.
 */
@RestController
@RequestMapping("/api/v1/loans")
@Tag(name = "Prêts", description = "Contrats, signature, décaissement, échéanciers")
public class LoanController {

    private final LoanService loans;
    private final DisbursementService disbursement;
    private final RepaymentService repayments;
    private final LoanCertificateService certificates;
    private final com.wince.loancore.loan.application.LoanWriteOffService writeOffs;
    private final ProductRepository products;

    public LoanController(LoanService loans, DisbursementService disbursement,
                          RepaymentService repayments, LoanCertificateService certificates,
                          com.wince.loancore.loan.application.LoanWriteOffService writeOffs,
                          ProductRepository products) {
        this.loans = loans;
        this.disbursement = disbursement;
        this.repayments = repayments;
        this.certificates = certificates;
        this.writeOffs = writeOffs;
        this.products = products;
    }

    public record WriteOffRequest(@NotBlank(message = "Le motif est obligatoire") String reason) {
    }

    public record SignRequest(@NotBlank(message = "Le code de confirmation est obligatoire") String confirmationCode) {
    }

    public record LoanResponse(
            UUID id, String loanNumber, UUID applicationId, UUID customerId, Long productId,
            BigDecimal principal, String currency, BigDecimal annualNominalRate, int termMonths,
            BigDecimal feeAmount, BigDecimal insuranceMonthly, BigDecimal teg, LoanStatus status,
            BigDecimal outstandingPrincipal, LocalDate firstDueDate, LocalDate maturityDate,
            Instant disbursedAt, String contractSha256, LocalDate contractValidUntil) {

        static LoanResponse from(Loan l) {
            return new LoanResponse(l.getId(), l.getLoanNumber(), l.getApplicationId(), l.getCustomerId(),
                    l.getProductId(), l.getPrincipal(), l.getCurrency(), l.getAnnualNominalRate(),
                    l.getTermMonths(), l.getFeeAmount(), l.getInsuranceMonthly(), l.getTeg(), l.getStatus(),
                    l.getOutstandingPrincipal(), l.getFirstDueDate(), l.getMaturityDate(),
                    l.getDisbursedAt(), l.getContractSha256(), l.getContractValidUntil());
        }
    }

    @Operation(summary = "Lister les prêts", description = "CUSTOMER : les siens ; personnel : tous")
    @GetMapping
    public List<LoanResponse> list(Authentication auth) {
        var actor = actor(auth);
        return loans.listFor(actor.id(), actor.role()).stream().map(LoanResponse::from).toList();
    }

    @Operation(summary = "Détail d'un prêt")
    @GetMapping("/{id}")
    public LoanResponse getOne(Authentication auth, @PathVariable UUID id) {
        var actor = actor(auth);
        return LoanResponse.from(loans.visibleTo(actor.id(), actor.role(), id));
    }

    @Operation(summary = "Échéancier",
            description = "Échéancier persisté après décaissement, sinon prévisionnel du contrat")
    @GetMapping("/{id}/schedule")
    public List<Installment> schedule(Authentication auth, @PathVariable UUID id) {
        var actor = actor(auth);
        Loan loan = loans.visibleTo(actor.id(), actor.role(), id);
        Product product = products.findById(loan.getProductId()).orElseThrow();
        return loans.scheduleFor(loan, product);
    }

    @Operation(summary = "Contrat PDF", description = "PDF émis à l'approbation, empreinte SHA-256 sur le prêt")
    @GetMapping("/{id}/contract.pdf")
    public ResponseEntity<byte[]> contractPdf(Authentication auth, @PathVariable UUID id) {
        var actor = actor(auth);
        Loan loan = loans.visibleTo(actor.id(), actor.role(), id);
        try {
            byte[] pdf = Files.readAllBytes(disbursement.contractPdfPath(loan));
            return ResponseEntity.ok()
                    .contentType(MediaType.APPLICATION_PDF)
                    .header(HttpHeaders.CONTENT_DISPOSITION,
                            "attachment; filename=\"contrat-" + loan.getLoanNumber() + ".pdf\"")
                    .body(pdf);
        } catch (IOException ex) {
            throw new LoanCoreException(ErrorCode.INTERNAL_ERROR, "Contrat PDF introuvable sur le stockage.");
        }
    }

    @Operation(summary = "Certificat de solde",
            description = "PDF émis à la clôture du prêt (RG-REP-06)")
    @GetMapping("/{id}/balance-certificate.pdf")
    public ResponseEntity<byte[]> balanceCertificate(Authentication auth, @PathVariable UUID id) {
        var actor = actor(auth);
        Loan loan = loans.visibleTo(actor.id(), actor.role(), id);
        try {
            byte[] pdf = Files.readAllBytes(certificates.pathFor(loan));
            return ResponseEntity.ok()
                    .contentType(MediaType.APPLICATION_PDF)
                    .header(HttpHeaders.CONTENT_DISPOSITION,
                            "attachment; filename=\"certificat-solde-" + loan.getLoanNumber() + ".pdf\"")
                    .body(pdf);
        } catch (IOException ex) {
            throw new LoanCoreException(ErrorCode.RESOURCE_NOT_FOUND,
                    "Certificat de solde indisponible : le prêt n'est pas clôturé.");
        }
    }

    @Operation(summary = "Signer le contrat",
            description = "CUSTOMER propriétaire ; déclenche le décaissement orchestré (RG-DSB-03)")
    @PostMapping("/{id}/sign")
    @PreAuthorize("hasRole('CUSTOMER')")
    public LoanResponse sign(Authentication auth, @PathVariable UUID id,
                             @RequestBody SignRequest req, HttpServletRequest httpRequest) {
        var actor = actor(auth);
        Loan loan = disbursement.signAndDisburse(actor.id(), id, req.confirmationCode(),
                httpRequest.getRemoteAddr());
        return LoanResponse.from(loan);
    }

    @Operation(summary = "Passer un prêt en perte",
            description = "CREDIT_MANAGER, motif obligatoire (RG-COL-06)")
    @PostMapping("/{id}/write-off")
    @PreAuthorize("hasRole('CREDIT_MANAGER')")
    public LoanResponse writeOff(Authentication auth, @PathVariable UUID id,
                                 @jakarta.validation.Valid @RequestBody WriteOffRequest request) {
        Actor actor = Actor.from(auth);
        return LoanResponse.from(writeOffs.writeOff(actor.id(), id, request.reason()));
    }

    @Operation(summary = "Relancer un décaissement en échec", description = "CREDIT_MANAGER (RG-DSB-04)")
    @PostMapping("/{id}/disbursement/retry")
    @PreAuthorize("hasRole('CREDIT_MANAGER')")
    public LoanResponse retryDisbursement(@PathVariable UUID id) {
        return LoanResponse.from(disbursement.disburse(id));
    }

    private Actor actor(Authentication auth) {
        return Actor.from(auth);
    }
}
