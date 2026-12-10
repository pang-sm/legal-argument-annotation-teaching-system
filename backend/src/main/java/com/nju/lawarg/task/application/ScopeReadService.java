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
        DocumentRepository.ScopeContext ctx = documents.scopeContext(scopeId)
                .orElseThrow(() -> ApiException.notFound("理由范围不存在"));
        return new ScopeView(scopeId, ctx.document().id(), ctx.document().documentType(),
                ctx.document().title(), ctx.document().answerPublic(), ctx.revision().frozenText(),
                ctx.scope().startCp(), ctx.scope().endCp(), ctx.scope().scopeHash());
    }

    @Override
    public ScopeView teachingSource(UUID scopeId, UUID teacherId) {
        var ctx = documents.scopeContext(scopeId)
                .orElseThrow(() -> ApiException.notFound("理由范围不存在"));
        if (!ctx.document().answerPublic() && !ctx.document().createdBy().equals(teacherId)) {
            throw ApiException.notFound("理由范围不存在");
        }
        return scope(scopeId);
    }
}
