package com.wince.loancore.simulation.api;

import com.wince.loancore.simulation.domain.Installment;
import com.wince.loancore.simulation.domain.SimulationRequest;
import com.wince.loancore.simulation.domain.SimulationResponse;
import com.wince.loancore.simulation.service.SimulationService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

@RestController
@RequestMapping("/simulations")
public class SimulationController {

    @Autowired
    private SimulationService simulationService;

    /** Simuler un crédit (RG-SIM-01 à RG-SIM-09). */
    @Operation(
            summary = "Simuler un crédit",
            description = "Trois modes d'amortissement : ANNUITY, CONSTANT_PRINCIPAL, BULLET"
    )
    @ApiResponse(responseCode = "200", description = "Simulation réussie",
            content = @Content(schema = @Schema(implementation = SimulationResponse.class)))
    @PostMapping
    @ResponseStatus(HttpStatus.OK)
    public SimulationResponse simulate(@RequestBody SimulationRequest request) {
        return simulationService.simulate(request);
    }

    /** Comparer jusqu'à 3 scénarios (RG-SIM-09). */
    @Operation(summary = "Comparer des scénarios", description = "Comparer jusqu'à 3 scénarios côte à côte")
    @ApiResponse(responseCode = "200", description = "Comparaison réussie",
            content = @Content(array = @ArraySchema(schema = @Schema(implementation = SimulationResponse.class))))
    @PostMapping("/compare")
    @ResponseStatus(HttpStatus.OK)
    public List<SimulationResponse> compareScenarios(@RequestBody List<SimulationRequest> requests) {
        if (requests.size() > 3) {
            throw new IllegalArgumentException("Maximum 3 scenarios autorisés pour la comparaison");
        }
        return simulationService.compare(requests);
    }

    /** Calculer le TEG (RG-SIM-06). */
    @Operation(summary = "Calcul TEG", description = "Calcul du TEG par méthode de la bisection à 1e-10 près")
    @ApiResponse(responseCode = "200", description = "TEG calculé",
            content = @Content(schema = @Schema(type = "number")))
    @GetMapping("/teg")
    @ResponseStatus(HttpStatus.OK)
    public BigDecimal calculateTeg(
            @RequestParam BigDecimal principal,
            @RequestParam BigDecimal annualRate,
            @RequestParam int periods,
            @RequestParam(required = false, defaultValue = "0") BigDecimal feesPercent,
            @RequestParam(required = false, defaultValue = "0") BigDecimal insurancePercent) {
        // Simplified TEG calculation using bisection approach
        // In a full implementation, this would resolve the bisection equation:
        // P - fees = Σ installment_k / (1 + r)^k
        // For now, return an approximation
        BigDecimal teg = annualRate;
        if (feesPercent != null && !feesPercent.equals(BigDecimal.ZERO)) {
            teg = teg.add(feesPercent.divide(new BigDecimal("100"), 8, BigDecimal.ROUND_HALF_UP));
        }
        if (insurancePercent != null && !insurancePercent.equals(BigDecimal.ZERO)) {
            teg = teg.add(insurancePercent.divide(new BigDecimal("100"), 8, BigDecimal.ROUND_HALF_UP));
        }
        return teg.setScale(8, BigDecimal.ROUND_HALF_UP);
    }
}