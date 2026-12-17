package com.wince.loancore.simulation.api;

import com.wince.loancore.simulation.domain.SimulationRequest;
import com.wince.loancore.simulation.domain.SimulationResponse;
import com.wince.loancore.simulation.service.SimulationService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Simulation de crédit (F-L3) — sans écriture en base.
 * Le TEG est calculé par bisection et retourné dans la réponse (RG-SIM-06).
 */
@RestController
@RequestMapping("/api/v1/simulations")
@Tag(name = "Simulations", description = "Échéanciers, TEG et comparaison d'offres")
public class SimulationController {

    private final SimulationService simulationService;

    public SimulationController(SimulationService simulationService) {
        this.simulationService = simulationService;
    }

    @Operation(summary = "Simuler un crédit",
            description = "Par produit (productId) ou avec des conditions explicites ; rejet si TEG > plafond d'usure")
    @PostMapping
    public SimulationResponse simulate(@Valid @RequestBody SimulationRequest request) {
        return simulationService.simulate(request);
    }

    @Operation(summary = "Comparer des scénarios", description = "Jusqu'à 3 scénarios côte à côte (RG-SIM-09)")
    @PostMapping("/compare")
    public List<SimulationResponse> compare(@RequestBody List<@Valid SimulationRequest> requests) {
        return simulationService.compare(requests);
    }
}
