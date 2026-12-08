package io.disputeiq.agent.api;

import io.disputeiq.agent.application.AgentTriageGraphUseCase;
import io.disputeiq.agent.application.CaseCopilotCommand;
import io.disputeiq.agent.application.CaseCopilotUseCase;
import io.disputeiq.agent.application.RecordRecommendationReviewCommand;
import io.disputeiq.agent.application.TriageCaseCommand;
import io.disputeiq.agent.application.TriageEvalHarnessUseCase;
import io.disputeiq.agent.domain.CaseCopilotReply;
import io.disputeiq.agent.domain.EvalSuiteReport;
import io.disputeiq.agent.domain.RecommendationReview;
import io.disputeiq.agent.domain.TriageRecommendation;
import jakarta.validation.Valid;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** REST and SSE endpoints for LangGraph4j dispute triage, conversational copilot, and CI evals. */
@RestController
@RequestMapping("/api/v1/agent")
public class AgentController {

    private static final int WORDS_PER_CHUNK = 4;

    private final AgentTriageGraphUseCase triageUseCase;
    private final TriageEvalHarnessUseCase evalHarnessUseCase;
    private final CaseCopilotUseCase copilotUseCase;

    public AgentController(
            AgentTriageGraphUseCase triageUseCase,
            TriageEvalHarnessUseCase evalHarnessUseCase,
            CaseCopilotUseCase copilotUseCase) {
        this.triageUseCase = triageUseCase;
        this.evalHarnessUseCase = evalHarnessUseCase;
        this.copilotUseCase = copilotUseCase;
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

    @PostMapping("/recommendations/{recommendationId}/review")
    public ResponseEntity<RecommendationReviewResponse> recordReview(
            @PathVariable UUID recommendationId, @Valid @RequestBody RecordReviewRequest request) {
        RecommendationReview review =
                triageUseCase.recordReview(
                        new RecordRecommendationReviewCommand(
                                recommendationId,
                                request.targetState(),
                                request.finalDraft(),
                                request.reviewerId()));
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(RecommendationReviewResponse.fromDomain(review));
    }

    @GetMapping("/feedback-candidates")
    public FeedbackCandidateListResponse listFeedbackCandidates() {
        List<FeedbackCandidateResponse> items =
                triageUseCase.listFeedbackCandidates().stream()
                        .map(FeedbackCandidateResponse::fromDomain)
                        .toList();
        return new FeedbackCandidateListResponse(items);
    }

    @GetMapping("/analytics")
    public AgentAnalyticsResponse getAnalytics() {
        return AgentAnalyticsResponse.fromDomain(triageUseCase.computeAnalytics());
    }

    @PostMapping("/evals/export-candidates")
    public EvalCandidateExportResponse exportEvalCandidates() {
        return new EvalCandidateExportResponse(triageUseCase.exportEvalCandidates());
    }

    @PostMapping("/evals/run")
    public EvalSuiteReport runGoldenEvals(@RequestBody(required = false) RunEvalsRequest request) {
        boolean includeReviewedCases =
                request != null && Boolean.TRUE.equals(request.includeReviewedCases());
        return evalHarnessUseCase.runGoldenSuite(includeReviewedCases);
    }

    @PostMapping(path = "/chat/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter streamCaseCopilot(@Valid @RequestBody CaseCopilotRequest request) {
        CaseCopilotReply reply =
                copilotUseCase.answer(
                        new CaseCopilotCommand(
                                request.caseId(),
                                request.externalReference(),
                                request.reasonCode(),
                                request.amountCents(),
                                request.currency(),
                                request.merchantName(),
                                request.cardholderClaim(),
                                request.question(),
                                request.evidenceSummaries(),
                                request.conversationHistory()));
        SseEmitter emitter = new SseEmitter(60_000L);
        Thread.startVirtualThread(() -> streamReply(emitter, reply));
        return emitter;
    }

    private static void streamReply(SseEmitter emitter, CaseCopilotReply reply) {
        try {
            emitter.send(SseEmitter.event().name("citations").data(reply.citations()));
            String[] words = reply.answer().split("\\s+");
            for (int i = 0; i < words.length; i += WORDS_PER_CHUNK) {
                int end = Math.min(words.length, i + WORDS_PER_CHUNK);
                StringBuilder chunk = new StringBuilder();
                if (i > 0) {
                    chunk.append(' ');
                }
                for (int j = i; j < end; j++) {
                    if (j > i) {
                        chunk.append(' ');
                    }
                    chunk.append(words[j]);
                }
                emitter.send(
                        SseEmitter.event().name("token").data(Map.of("text", chunk.toString())));
                Thread.sleep(10L);
            }
            emitter.send(
                    SseEmitter.event()
                            .name("done")
                            .data(
                                    Map.of(
                                            "replyId",
                                            reply.replyId(),
                                            "caseId",
                                            reply.caseId(),
                                            "groundednessScore",
                                            reply.groundednessScore(),
                                            "redactedTokensCount",
                                            reply.redactedTokensCount(),
                                            "citations",
                                            reply.citations(),
                                            "createdAt",
                                            reply.createdAt())));
            emitter.complete();
        } catch (IOException ex) {
            emitter.completeWithError(ex);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            emitter.complete();
        }
    }
}
