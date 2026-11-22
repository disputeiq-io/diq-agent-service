package io.disputeiq.agent.api;

import io.disputeiq.agent.application.AgentTriageGraphUseCase;
import io.disputeiq.agent.application.TriageCaseCommand;
import io.disputeiq.agent.application.TriageEvalHarnessUseCase;
import io.disputeiq.agent.domain.EvalSuiteReport;
import io.disputeiq.agent.domain.TriageRecommendation;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** REST endpoints for LangGraph4j dispute triage orchestration and CI eval execution. */
@RestController
@RequestMapping("/api/v1/agent")
public class AgentController {

    private final AgentTriageGraphUseCase triageUseCase;
    private final TriageEvalHarnessUseCase evalHarnessUseCase;

    public AgentController(
            AgentTriageGraphUseCase triageUseCase, TriageEvalHarnessUseCase evalHarnessUseCase) {
        this.triageUseCase = triageUseCase;
        this.evalHarnessUseCase = evalHarnessUseCase;
    }

    @PostMapping("/triage")
    public ResponseEntity<AgentTriageResponse> runTriage(
            @Valid @RequestBody TriageCaseRequest request) {
        TriageRecommendation recommendation =
                triageUseCase.executeTriage(
                        new TriageCaseCommand(
                                request.caseId(),
                                request.externalReference(),
                                request.reasonCode(),
                                request.amountCents(),
                                request.currency(),
                                request.merchantName(),
                                request.cardholderClaim(),
                                request.evidenceCount(),
                                request.evidenceSummaries()));
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(AgentTriageResponse.fromDomain(recommendation));
    }

    @GetMapping("/recommendations")
    public RecommendationListResponse listRecommendations(
            @RequestParam(required = false) UUID caseId) {
        List<AgentTriageResponse> items =
                triageUseCase.listForCurrentTenant(caseId).stream()
                        .map(AgentTriageResponse::fromDomain)
                        .toList();
        return new RecommendationListResponse(items);
    }

    @PostMapping("/evals/run")
    public EvalSuiteReport runGoldenEvals() {
        return evalHarnessUseCase.runGoldenSuite();
    }
}
