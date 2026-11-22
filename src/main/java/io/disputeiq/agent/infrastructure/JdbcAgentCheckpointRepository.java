package io.disputeiq.agent.infrastructure;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.disputeiq.agent.domain.AgentCheckpointRepository;
import io.disputeiq.agent.domain.CitationRef;
import io.disputeiq.agent.domain.GraphStepTrace;
import io.disputeiq.agent.domain.TriageDecision;
import io.disputeiq.agent.domain.TriageRecommendation;
import io.disputeiq.events.v1.AiCaseTriagedEvent;
import io.disputeiq.events.v1.AiRecommendationGeneratedEvent;
import io.disputeiq.events.v1.TopicNames;
import io.disputeiq.platform.tenancy.TenantId;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/**
 * JDBC repository persisting triage recommendations, 6-node graph checkpoints, and atomic outbox
 * events inside a single transaction with Postgres RLS context.
 */
@Repository
public class JdbcAgentCheckpointRepository implements AgentCheckpointRepository {

    private static final TypeReference<List<String>> STRING_LIST_TYPE = new TypeReference<>() {};
    private static final TypeReference<List<CitationRef>> CITATION_LIST_TYPE =
            new TypeReference<>() {};
    private static final TypeReference<List<GraphStepTrace>> TRACE_LIST_TYPE =
            new TypeReference<>() {};

    private final JdbcClient jdbcClient;
    private final TenantRlsContext rlsContext;
    private final ObjectMapper objectMapper;

    public JdbcAgentCheckpointRepository(
            JdbcClient jdbcClient, TenantRlsContext rlsContext, ObjectMapper objectMapper) {
        this.jdbcClient = jdbcClient;
        this.rlsContext = rlsContext;
        this.objectMapper = objectMapper;
    }

    @Override
    @Transactional
    public TriageRecommendation saveRecommendationAndCheckpoints(TriageRecommendation rec) {
        rlsContext.apply(jdbcClient, rec.tenantId());
        OffsetDateTime createdAt = OffsetDateTime.ofInstant(rec.createdAt(), ZoneOffset.UTC);

        jdbcClient
                .sql(
                        """
                        INSERT INTO triage_recommendation (
                            id, tenant_id, case_id, reason_code, decision, confidence_score,
                            groundedness_score, citation_precision, prompt_version,
                            evidence_gaps_json, representment_draft, citations_json,
                            step_traces_json, created_at
                        ) VALUES (
                            :id, :tenantId, :caseId, :reasonCode, :decision, :confidenceScore,
                            :groundednessScore, :citationPrecision, :promptVersion,
                            :evidenceGapsJson, :representmentDraft, :citationsJson,
                            :stepTracesJson, :createdAt
                        )
                        """)
                .param("id", rec.recommendationId())
                .param("tenantId", rec.tenantId().value())
                .param("caseId", rec.caseId())
                .param("reasonCode", rec.reasonCode())
                .param("decision", rec.decision().name())
                .param("confidenceScore", rec.confidenceScore())
                .param("groundednessScore", rec.groundednessScore())
                .param("citationPrecision", rec.citationPrecision())
                .param("promptVersion", rec.promptVersion())
                .param("evidenceGapsJson", toJson(rec.evidenceGaps()))
                .param("representmentDraft", rec.representmentDraft())
                .param("citationsJson", toJson(rec.citations()))
                .param("stepTracesJson", toJson(rec.stepTraces()))
                .param("createdAt", createdAt)
                .update();

        List<GraphStepTrace> steps = rec.stepTraces();
        for (int i = 0; i < steps.size(); i++) {
            GraphStepTrace trace = steps.get(i);
            jdbcClient
                    .sql(
                            """
                            INSERT INTO agent_run_checkpoint (
                                id, tenant_id, recommendation_id, case_id, step_order,
                                node_name, status, summary, duration_ms, created_at
                            ) VALUES (
                                :id, :tenantId, :recommendationId, :caseId, :stepOrder,
                                :nodeName, :status, :summary, :durationMs, :createdAt
                            )
                            """)
                    .param("id", UUID.randomUUID())
                    .param("tenantId", rec.tenantId().value())
                    .param("recommendationId", rec.recommendationId())
                    .param("caseId", rec.caseId())
                    .param("stepOrder", i + 1)
                    .param("nodeName", trace.node())
                    .param("status", trace.status())
                    .param("summary", trace.summary())
                    .param("durationMs", trace.durationMs())
                    .param("createdAt", createdAt)
                    .update();
        }

        UUID triagedEventId = UUID.randomUUID();
        AiCaseTriagedEvent triagedEvent =
                new AiCaseTriagedEvent(
                        triagedEventId.toString(),
                        rec.tenantId().toString(),
                        rec.caseId().toString(),
                        rec.reasonCode(),
                        rec.decision().name(),
                        rec.confidenceScore(),
                        rec.promptVersion(),
                        rec.createdAt().toString());
        insertOutbox(
                triagedEventId,
                rec.tenantId(),
                rec.caseId(),
                TopicNames.AI_CASE_TRIAGED_V1,
                triagedEvent,
                createdAt);

        UUID recEventId = UUID.randomUUID();
        List<String> citedCodes = rec.citations().stream().map(CitationRef::ruleCode).toList();
        AiRecommendationGeneratedEvent recEvent =
                new AiRecommendationGeneratedEvent(
                        recEventId.toString(),
                        rec.tenantId().toString(),
                        rec.recommendationId().toString(),
                        rec.caseId().toString(),
                        rec.decision().name(),
                        rec.confidenceScore(),
                        rec.groundednessScore(),
                        citedCodes,
                        rec.promptVersion(),
                        rec.createdAt().toString());
        insertOutbox(
                recEventId,
                rec.tenantId(),
                rec.caseId(),
                TopicNames.AI_RECOMMENDATION_GENERATED_V1,
                recEvent,
                createdAt);
        return rec;
    }

    @Override
    @Transactional(readOnly = true)
    public List<TriageRecommendation> findByTenant(TenantId tenantId, UUID caseId) {
        rlsContext.apply(jdbcClient, tenantId);
        if (caseId == null) {
            return jdbcClient
                    .sql(
                            """
                            SELECT id, tenant_id, case_id, reason_code, decision, confidence_score,
                                   groundedness_score, citation_precision, prompt_version,
                                   evidence_gaps_json, representment_draft, citations_json,
                                   step_traces_json, created_at
                              FROM triage_recommendation
                             WHERE tenant_id = :tenantId
                             ORDER BY created_at DESC
                            """)
                    .param("tenantId", tenantId.value())
                    .query(this::mapRow)
                    .list();
        }
        return jdbcClient
                .sql(
                        """
                        SELECT id, tenant_id, case_id, reason_code, decision, confidence_score,
                               groundedness_score, citation_precision, prompt_version,
                               evidence_gaps_json, representment_draft, citations_json,
                               step_traces_json, created_at
                          FROM triage_recommendation
                         WHERE tenant_id = :tenantId AND case_id = :caseId
                         ORDER BY created_at DESC
                        """)
                .param("tenantId", tenantId.value())
                .param("caseId", caseId)
                .query(this::mapRow)
                .list();
    }

    private void insertOutbox(
            UUID eventId,
            TenantId tenantId,
            UUID caseId,
            String topic,
            Object payload,
            OffsetDateTime createdAt) {
        jdbcClient
                .sql(
                        """
                        INSERT INTO outbox_event (
                            id, tenant_id, aggregate_type, aggregate_id,
                            event_type, topic, payload_json, status, created_at
                        ) VALUES (
                            :id, :tenantId, :aggregateType, :aggregateId,
                            :eventType, :topic, :payloadJson, :status, :createdAt
                        )
                        """)
                .param("id", eventId)
                .param("tenantId", tenantId.value())
                .param("aggregateType", "DISPUTE_CASE")
                .param("aggregateId", caseId.toString())
                .param("eventType", topic)
                .param("topic", topic)
                .param("payloadJson", toJson(payload))
                .param("status", "PENDING")
                .param("createdAt", createdAt)
                .update();
    }

    private TriageRecommendation mapRow(ResultSet rs, int rowNum) throws SQLException {
        return new TriageRecommendation(
                rs.getObject("id", UUID.class),
                new TenantId(rs.getObject("tenant_id", UUID.class)),
                rs.getObject("case_id", UUID.class),
                rs.getString("reason_code"),
                TriageDecision.valueOf(rs.getString("decision")),
                rs.getDouble("confidence_score"),
                rs.getDouble("groundedness_score"),
                rs.getDouble("citation_precision"),
                rs.getString("prompt_version"),
                fromJson(rs.getString("evidence_gaps_json"), STRING_LIST_TYPE),
                rs.getString("representment_draft"),
                fromJson(rs.getString("citations_json"), CITATION_LIST_TYPE),
                fromJson(rs.getString("step_traces_json"), TRACE_LIST_TYPE),
                rs.getObject("created_at", OffsetDateTime.class).toInstant());
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize agent payload", ex);
        }
    }

    private <T> T fromJson(String json, TypeReference<T> typeRef) {
        try {
            return objectMapper.readValue(json, typeRef);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to deserialize agent payload", ex);
        }
    }
}
