alter table document_revision
    add column revised_by uuid references user_account(id),
    add column redaction_scope text,
    add column redaction_note text,
    add constraint ck_document_redaction_evidence check (
        (redaction_scope is null and redaction_note is null)
        or (redaction_scope is not null and char_length(btrim(redaction_scope)) between 1 and 1000
            and redaction_note is not null and char_length(btrim(redaction_note)) between 1 and 2000
            and revised_by is not null)
    );
