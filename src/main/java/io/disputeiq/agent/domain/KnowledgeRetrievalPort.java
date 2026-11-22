package io.disputeiq.agent.domain;

import io.disputeiq.platform.tenancy.TenantId;
import java.util.List;

/** Port for retrieving tenant-accessible rulebook and playbook chunks via hybrid RAG search. */
public interface KnowledgeRetrievalPort {

    List<CitationRef> retrieveRules(TenantId tenantId, String query, String reasonCode, int topK);
}
