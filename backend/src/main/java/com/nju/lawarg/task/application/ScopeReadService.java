package com.nju.lawarg.task.application;

import com.nju.lawarg.common.ApiException;
import com.nju.lawarg.common.port.ScopeReadPort;
import com.nju.lawarg.task.infrastructure.DocumentRepository;
import org.springframework.stereotype.Service;

import java.util.UUID;

@Service
public class ScopeReadService implements ScopeReadPort {

    private final DocumentRepository documents;

    public ScopeReadService(DocumentRepository documents) {
        this.documents = documents;
    }

    @Override
    public ScopeView scope(UUID scopeId) {
        return view(context(scopeId));
    }

    @Override
    public ScopeEvidence evidence(UUID scopeId) {
        var ctx = context(scopeId);
        var revision = ctx.revision();
        return new ScopeEvidence(view(ctx), revision.id(), revision.revisionNo(), revision.textHash(),
                ctx.document().sourceUri(), ctx.scope().confirmedAt(), com.nju.lawarg.common.Json.mapper().valueToTree(
                        documents.metadata(ctx.document().id(), ctx.document().documentType())), revision.redaction());
    }

    private DocumentRepository.ScopeContext context(UUID scopeId) {
        return documents.scopeContext(scopeId).orElseThrow(() -> ApiException.notFound("理由范围不存在"));
    }

    private ScopeView view(DocumentRepository.ScopeContext ctx) {
        return new ScopeView(ctx.scope().id(), ctx.document().id(), ctx.document().documentType(),
                ctx.document().title(), ctx.document().answerPublic(), ctx.revision().frozenText(),
                ctx.scope().startCp(), ctx.scope().endCp(), ctx.scope().scopeHash());
    }

    @Override
    public ScopeView teachingSource(UUID scopeId, UUID teacherId) {
        var ctx = context(scopeId);
        if (!ctx.document().answerPublic() && !ctx.document().createdBy().equals(teacherId)) {
            throw ApiException.notFound("理由范围不存在");
        }
        return view(ctx);
    }
}
