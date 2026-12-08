-- =============================================================================
-- 法律论证标注与教学支持系统 —— 初始数据库结构
-- 依据《完整设计文档》§5 数据设计。所有时间使用 timestamptz，主键使用 UUID。
-- 偏移量一律为 UTF-8 文本的 Unicode 码点下标，区间左闭右开 [start_cp, end_cp)。
-- =============================================================================

-- ---------------------------------------------------------------- 账号与权限
create table user_account (
    id             uuid primary key,
    login_name     varchar(64)  not null,
    display_name   varchar(100) not null,
    password_hash  text         not null,
    status         varchar(16)  not null,
    auth_revision  bigint       not null default 0,
    created_at     timestamptz  not null default now(),
    updated_at     timestamptz  not null default now(),
    constraint uq_user_login unique (login_name),
    constraint ck_user_status check (status in ('ACTIVE', 'DISABLED'))
);

create table role_grant (
    id          uuid primary key,
    user_id     uuid        not null references user_account (id),
    role_code   varchar(24) not null,
    granted_by  uuid        not null references user_account (id),
    granted_at  timestamptz not null default now(),
    revoked_at  timestamptz,
    constraint ck_role_code check (role_code in
        ('ADMIN', 'CREATOR', 'ANNOTATOR', 'ADJUDICATOR', 'TEACHER', 'STUDENT'))
);
create unique index uq_role_grant_active on role_grant (user_id, role_code) where revoked_at is null;
create index ix_role_grant_user on role_grant (user_id);

create table role_application (
    id              uuid primary key,
    user_id         uuid        not null references user_account (id),
    requested_role  varchar(24) not null,
    state           varchar(16) not null,
    reason          text,
    decided_by      uuid references user_account (id),
    decided_at      timestamptz,
    created_at      timestamptz not null default now(),
    constraint ck_role_app_role check (requested_role in ('STUDENT', 'ANNOTATOR')),
    constraint ck_role_app_state check (state in ('PENDING', 'APPROVED', 'REJECTED')),
    constraint ck_role_app_decided check (
        (state = 'PENDING' and decided_by is null and decided_at is null)
        or (state in ('APPROVED', 'REJECTED') and decided_by is not null and decided_at is not null))
);
create unique index uq_role_app_pending on role_application (user_id, requested_role) where state = 'PENDING';

create table login_session (
    id          uuid primary key,
    token_hash  varchar(128) not null,
    user_id     uuid         not null references user_account (id),
    expires_at  timestamptz  not null,
    revoked_at  timestamptz,
    created_at  timestamptz  not null default now(),
    constraint uq_session_token unique (token_hash)
);
create index ix_session_user on login_session (user_id);

-- ---------------------------------------------------------------- 文件
create table file_object (
    id             uuid primary key,
    storage_key    text         not null,
    original_name  text         not null,
    media_type     varchar(100) not null,
    sha256         char(64)     not null,
    byte_size      bigint       not null,
    owner_id       uuid         not null references user_account (id),
    state          varchar(16)  not null,
    created_at     timestamptz  not null default now(),
    constraint uq_file_key unique (storage_key),
    constraint ck_file_size check (byte_size >= 0),
    constraint ck_file_state check (state in ('ACTIVE', 'DELETED'))
);

-- ---------------------------------------------------------------- 指南
create table guide_version (
    id            uuid primary key,
    version_code  varchar(32) not null,
    source_file_id uuid references file_object (id),
    source_hash   char(64)    not null,
    state         varchar(16) not null,
    confirmed_by  uuid references user_account (id),
    effective_at  timestamptz,
    created_at    timestamptz not null default now(),
    updated_at    timestamptz not null default now(),
    constraint uq_guide_code_hash unique (version_code, source_hash),
    constraint ck_guide_state check (state in ('DRAFT', 'ACTIVE', 'RETIRED'))
);

create table guide_entry (
    id                uuid primary key,
    guide_version_id  uuid        not null references guide_version (id),
    section_key       varchar(64) not null,
    title             text        not null,
    body              text        not null,
    example_ref       text,
    ordinal           int         not null default 0,
    created_at        timestamptz not null default now(),
    constraint uq_guide_entry unique (guide_version_id, section_key)
);

create table label_definition (
    id                uuid primary key,
    guide_version_id  uuid        not null references guide_version (id),
    code              varchar(16) not null,
    base_type         varchar(16) not null,
    is_proposition    boolean     not null,
    section_key       varchar(64) not null,
    definition        text        not null,
    created_at        timestamptz not null default now(),
    constraint uq_label_code unique (guide_version_id, code),
    constraint fk_label_section foreign key (guide_version_id, section_key)
        references guide_entry (guide_version_id, section_key),
    constraint ck_label_base check (base_type in
        ('SF', 'GF', 'SM', 'GM', 'IS', 'AS', 'SS', 'JG', 'JD', 'NON_O'))
);

-- ---------------------------------------------------------------- 文书
create table case_document (
    id             uuid primary key,
    document_type  varchar(16) not null,
    title          text        not null,
    source_uri     text,
    answer_public  boolean     not null,
    created_by     uuid        not null references user_account (id),
    created_at     timestamptz not null default now(),
    constraint ck_doc_type check (document_type in ('ORDINARY', 'GUIDING', 'REFERENCE'))
);

create table document_revision (
    id             uuid primary key,
    document_id    uuid        not null references case_document (id),
    source_file_id uuid references file_object (id),
    revision_no    int         not null,
    frozen_text    text        not null,
    text_hash      char(64)    not null,
    parse_note     text,
    created_at     timestamptz not null default now(),
    constraint uq_doc_revision unique (document_id, revision_no),
    constraint ck_doc_revision_no check (revision_no >= 1)
);

create table reason_scope (
    id                   uuid primary key,
    document_revision_id uuid        not null references document_revision (id),
    start_cp             int         not null,
    end_cp               int         not null,
    confirmed_by         uuid        not null references user_account (id),
    confirmed_at         timestamptz not null default now(),
    scope_hash           char(64)    not null,
    created_at           timestamptz not null default now(),
    constraint ck_scope_range check (start_cp >= 0 and end_cp > start_cp)
);

create table ordinary_metadata (
    document_id   uuid primary key references case_document (id),
    case_no       text,
    court_name    text,
    court_level   varchar(16),
    trial_level   varchar(16),
    judgment_date date,
    case_nature   varchar(16),
    cause_of_action text,
    result_type   varchar(32)
);

create table guiding_metadata (
    document_id      uuid primary key references case_document (id),
    case_name        text,
    publication_date date,
    case_type        varchar(16),
    related_articles text,
    key_points       text
);

create table reference_metadata (
    document_id      uuid primary key references case_document (id),
    case_name        text,
    repository_no    text,
    case_type        varchar(16),
    related_articles text,
    holding_summary  text
);

-- ---------------------------------------------------------------- 任务
create table annotation_task (
    id                uuid primary key,
    name              text        not null,
    scope_id          uuid        not null references reason_scope (id),
    guide_version_id  uuid        not null references guide_version (id),
    kind              varchar(16) not null,
    created_by        uuid        not null references user_account (id),
    active_seg_id     uuid,
    current_final_id  uuid,
    demo_state        varchar(16),
    revision          bigint      not null default 0,
    created_at        timestamptz not null default now(),
    updated_at        timestamptz not null default now(),
    constraint ck_task_kind check (kind in ('FORMAL', 'DEMO')),
    constraint ck_task_demo_state check (
        demo_state is null or demo_state in ('PREPARING', 'IN_REVIEW', 'PUBLISHED', 'REJECTED')),
    constraint ck_task_demo_kind check (
        (kind = 'FORMAL' and demo_state is null) or (kind = 'DEMO' and demo_state is not null))
);

create table task_member (
    id           uuid primary key,
    task_id      uuid        not null references annotation_task (id),
    user_id      uuid        not null references user_account (id),
    member_kind  varchar(20) not null,
    assigned_at  timestamptz not null default now(),
    ended_at     timestamptz,
    constraint ck_member_kind check (member_kind in ('ANNOTATOR', 'ADJUDICATOR', 'MANAGER'))
);
create unique index uq_task_member_active on task_member (task_id, user_id, member_kind) where ended_at is null;
create unique index uq_task_adjudicator_active on task_member (task_id) where member_kind = 'ADJUDICATOR' and ended_at is null;
create index ix_task_member_user on task_member (user_id) where ended_at is null;

create table segmentation_version (
    id            uuid primary key,
    task_id       uuid        not null references annotation_task (id),
    kind          varchar(16) not null,
    owner_id      uuid references user_account (id),
    state         varchar(16) not null,
    scope_id      uuid        not null references reason_scope (id),
    parent_id     uuid references segmentation_version (id),
    confirmed_by  uuid references user_account (id),
    content_hash  char(64)    not null,
    revision      bigint      not null default 0,
    created_at    timestamptz not null default now(),
    updated_at    timestamptz not null default now(),
    constraint uq_seg_version_task unique (id, task_id),
    constraint ck_seg_kind check (kind in ('PROPOSAL', 'UNIFIED')),
    constraint ck_seg_state check (state in ('DRAFT', 'SUBMITTED', 'CONFIRMED')),
    constraint ck_seg_role check (
        (kind = 'PROPOSAL' and owner_id is not null and confirmed_by is null)
        or (kind = 'UNIFIED' and owner_id is null and confirmed_by is not null))
);
create unique index uq_seg_proposal_owner on segmentation_version (task_id, owner_id)
    where kind = 'PROPOSAL' and state in ('DRAFT', 'SUBMITTED');

create table segment (
    id             uuid primary key,
    seg_version_id uuid not null references segmentation_version (id),
    ordinal        int  not null,
    start_cp       int  not null,
    end_cp         int  not null,
    quote_text     text not null,
    created_at     timestamptz not null default now(),
    constraint uq_segment_ordinal unique (seg_version_id, ordinal),
    constraint uq_segment_id_version unique (id, seg_version_id),
    constraint ck_segment_range check (start_cp >= 0 and end_cp > start_cp)
);
create index ix_segment_version on segment (seg_version_id, ordinal);

create table segmentation_source (
    unified_id    uuid        not null references segmentation_version (id),
    proposal_id   uuid        not null references segmentation_version (id),
    decision_note text        not null,
    primary key (unified_id, proposal_id)
);

create table metric_definition (
    id            uuid primary key,
    stage         varchar(20) not null,
    unit          text        not null,
    formula       text        not null,
    missing_policy text       not null,
    version_code  varchar(32) not null unique,
    state         varchar(16) not null,
    confirmed_by  uuid references user_account (id),
    confirmed_at  timestamptz,
    created_at    timestamptz not null default now(),
    constraint ck_metric_state check (state in ('PROPOSED', 'CONFIRMED', 'RETIRED'))
);

create table metric_record (
    id             uuid primary key,
    task_id        uuid        not null references annotation_task (id),
    definition_id  uuid        not null references metric_definition (id),
    input_ids      jsonb       not null,
    scope_hash     char(64)    not null,
    numerator      numeric,
    denominator    numeric,
    value          numeric,
    evidence       text        not null,
    recorded_by    uuid        not null references user_account (id),
    confirmed      boolean     not null default false,
    created_at     timestamptz not null default now(),
    constraint ck_metric_value check (value is null or (value >= 0 and value <= 1)),
    constraint ck_metric_denominator check (denominator is null or denominator <> 0)
);

create table version_validity (
    id          uuid primary key,
    object_kind varchar(24) not null,
    object_id   uuid        not null,
    state       varchar(16) not null,
    reason_code varchar(40),
    basis_id    uuid,
    changed_by  uuid        not null references user_account (id),
    created_at  timestamptz not null default now(),
    constraint ck_validity_state check (state in ('VALID', 'STALE', 'SUPERSEDED'))
);
create index ix_validity_object on version_validity (object_kind, object_id, created_at);

-- ---------------------------------------------------------------- 草稿与快照
create table annotation_draft (
    id                uuid primary key,
    task_id           uuid        not null references annotation_task (id),
    owner_id          uuid        not null references user_account (id),
    seg_version_id    uuid        not null references segmentation_version (id),
    guide_version_id  uuid        not null references guide_version (id),
    payload           jsonb       not null,
    content_hash      char(64)    not null,
    revision          bigint      not null default 0,
    created_at        timestamptz not null default now(),
    updated_at        timestamptz not null default now(),
    constraint uq_draft_owner unique (task_id, owner_id)
);

create table annotation_snapshot (
    id                    uuid primary key,
    task_id               uuid        not null references annotation_task (id),
    owner_id              uuid references user_account (id),
    source_kind           varchar(16) not null,
    seg_version_id        uuid        not null references segmentation_version (id),
    guide_version_id      uuid        not null references guide_version (id),
    submitted_at          timestamptz not null default now(),
    content_hash          char(64)    not null,
    source_draft_revision bigint,
    constraint uq_snapshot_version unique (id, seg_version_id, guide_version_id),
    constraint uq_snapshot_task unique (id, task_id),
    constraint ck_snapshot_kind check (source_kind in ('PERSONAL', 'FINAL')),
    constraint ck_snapshot_owner check (
        (source_kind = 'PERSONAL' and owner_id is not null)
        or (source_kind = 'FINAL' and owner_id is null))
);
create index ix_snapshot_task on annotation_snapshot (task_id, seg_version_id, source_kind, submitted_at);

create table element_annotation (
    snapshot_id      uuid        not null,
    seg_version_id   uuid        not null,
    segment_id       uuid        not null,
    label_code       varchar(16) not null,
    guide_version_id uuid        not null,
    proposition_text text,
    primary key (snapshot_id, segment_id),
    constraint fk_element_segment foreign key (segment_id, seg_version_id)
        references segment (id, seg_version_id),
    constraint fk_element_snapshot foreign key (snapshot_id, seg_version_id, guide_version_id)
        references annotation_snapshot (id, seg_version_id, guide_version_id),
    constraint fk_element_label foreign key (guide_version_id, label_code)
        references label_definition (guide_version_id, code)
);

create table relation_expr (
    snapshot_id     uuid    not null references annotation_snapshot (id),
    node_id         uuid    not null,
    kind            char(1) not null,
    canonical_hash  char(64) not null,
    primary key (snapshot_id, node_id),
    constraint ck_relation_kind check (kind in ('S', 'A', 'J', 'M', 'I'))
);
create index ix_relation_hash on relation_expr (snapshot_id, canonical_hash);

create table relation_argument (
    snapshot_id     uuid not null,
    parent_node_id  uuid not null,
    arg_index       int  not null,
    segment_id      uuid,
    child_node_id   uuid,
    primary key (snapshot_id, parent_node_id, arg_index),
    constraint fk_arg_parent foreign key (snapshot_id, parent_node_id)
        references relation_expr (snapshot_id, node_id),
    constraint fk_arg_child foreign key (snapshot_id, child_node_id)
        references relation_expr (snapshot_id, node_id),
    constraint fk_arg_segment foreign key (snapshot_id, segment_id)
        references element_annotation (snapshot_id, segment_id),
    constraint ck_arg_exclusive check (
        (segment_id is not null and child_node_id is null)
        or (segment_id is null and child_node_id is not null)),
    constraint ck_arg_index check (arg_index >= 0)
);
create index ix_arg_child on relation_argument (snapshot_id, child_node_id);

create table relation_root (
    snapshot_id uuid not null references annotation_snapshot (id),
    root_order  int  not null,
    node_id     uuid not null,
    primary key (snapshot_id, root_order),
    constraint fk_root_node foreign key (snapshot_id, node_id)
        references relation_expr (snapshot_id, node_id)
);

-- 任务的活动切割与最终结果必须属于本任务（延迟约束避免建表循环依赖）
alter table annotation_task
    add constraint fk_task_active_seg foreign key (active_seg_id, id)
        references segmentation_version (id, task_id) deferrable initially deferred;
alter table annotation_task
    add constraint fk_task_current_final foreign key (current_final_id, id)
        references annotation_snapshot (id, task_id) deferrable initially deferred;

-- ---------------------------------------------------------------- 裁定
create table adjudication_draft (
    id               uuid primary key,
    task_id          uuid        not null unique references annotation_task (id),
    seg_version_id   uuid        not null references segmentation_version (id),
    guide_version_id uuid        not null references guide_version (id),
    payload          jsonb       not null,
    revision         bigint      not null default 0,
    graph_confirmed  boolean     not null default false,
    created_at       timestamptz not null default now(),
    updated_at       timestamptz not null default now()
);

create table adjudication_decision (
    id                 uuid primary key,
    task_id            uuid         not null references annotation_task (id),
    seg_version_id     uuid         not null,
    target_kind        varchar(20)  not null,
    target_key         text         not null,
    source_snapshot_id uuid,
    source_item_id     text,
    decided_value      jsonb,
    action             varchar(16)  not null,
    reason             text         not null,
    decided_by         uuid         not null references user_account (id),
    previous_decision_id uuid references adjudication_decision (id),
    created_at         timestamptz  not null default now(),
    constraint fk_decision_seg foreign key (seg_version_id, task_id)
        references segmentation_version (id, task_id),
    constraint fk_decision_source foreign key (source_snapshot_id, task_id)
        references annotation_snapshot (id, task_id),
    constraint ck_decision_kind check (target_kind in ('ELEMENT', 'RELATION', 'ROOT_SET', 'GRAPH')),
    constraint ck_decision_action check (action in ('ADOPT', 'RELABEL', 'REVOKE', 'CONFIRM_GRAPH')),
    constraint ck_decision_source check (
        (action = 'ADOPT' and source_snapshot_id is not null and source_item_id is not null)
        or (action = 'RELABEL' and decided_value is not null)
        or (action = 'REVOKE' and previous_decision_id is not null)
        or (action = 'CONFIRM_GRAPH'))
);
create index ix_decision_task on adjudication_decision (task_id, created_at);

create table final_snapshot_decision (
    final_snapshot_id uuid not null references annotation_snapshot (id),
    decision_id       uuid not null references adjudication_decision (id),
    primary key (final_snapshot_id, decision_id)
);

create table review_issue (
    id               uuid primary key,
    task_id          uuid        not null references annotation_task (id),
    object_ref       jsonb       not null,
    question         text        not null,
    state            varchar(16) not null,
    opinion          text,
    confirmed_person text,
    evidence         text,
    recorded_by      uuid        not null references user_account (id),
    resolved_at      timestamptz,
    created_at       timestamptz not null default now(),
    constraint ck_review_state check (state in ('PENDING', 'RESOLVED')),
    constraint ck_review_resolved check (
        (state = 'PENDING' and opinion is null and resolved_at is null)
        or (state = 'RESOLVED' and opinion is not null and confirmed_person is not null
            and evidence is not null and resolved_at is not null))
);
create index ix_review_task on review_issue (task_id, state);

create table operation_receipt (
    id           uuid primary key,
    actor_id     uuid        not null references user_account (id),
    scope_kind   varchar(16) not null,
    scope_id     uuid        not null,
    operation_id uuid        not null,
    request_hash char(64)    not null,
    result_id    uuid        not null,
    result_kind  varchar(24) not null,
    created_at   timestamptz not null default now(),
    constraint uq_receipt unique (actor_id, scope_kind, scope_id, operation_id)
);

-- ---------------------------------------------------------------- 教学
create table teaching_activity (
    id               uuid primary key,
    name             text        not null,
    teacher_id       uuid        not null references user_account (id),
    scope_id         uuid        not null references reason_scope (id),
    guide_version_id uuid        not null references guide_version (id),
    answer_key_id    uuid,
    state            varchar(16) not null,
    revision         bigint      not null default 0,
    segment_plan     jsonb       not null default '[]'::jsonb,
    created_at       timestamptz not null default now(),
    updated_at       timestamptz not null default now(),
    constraint ck_activity_state check (state in ('DRAFT', 'OPEN', 'CLOSED'))
);

create table activity_member (
    id          uuid primary key,
    activity_id uuid        not null references teaching_activity (id),
    learner_id  uuid        not null references user_account (id),
    eligibility varchar(24) not null,
    joined_at   timestamptz not null default now(),
    ended_at    timestamptz,
    constraint ck_member_eligibility check (eligibility in ('STUDENT', 'TRAINED_ANNOTATOR'))
);
create unique index uq_activity_member_active on activity_member (activity_id, learner_id) where ended_at is null;

create table answer_key_version (
    id               uuid primary key,
    activity_id      uuid        not null references teaching_activity (id),
    version_no       int         not null,
    guide_version_id uuid        not null references guide_version (id),
    state            varchar(16) not null,
    confirmed_by     uuid        not null references user_account (id),
    created_at       timestamptz not null default now(),
    constraint uq_answer_key_version unique (activity_id, version_no),
    constraint ck_answer_key_state check (state in ('DRAFT', 'PUBLISHED', 'RETIRED'))
);

alter table teaching_activity
    add constraint fk_activity_answer foreign key (answer_key_id)
        references answer_key_version (id) deferrable initially deferred;

create table answer_item (
    id             uuid primary key,
    answer_key_id  uuid        not null references answer_key_version (id),
    item_key       varchar(64) not null,
    dimension      varchar(24) not null,
    expected_value jsonb       not null,
    guide_section  varchar(64) not null,
    enabled        boolean     not null default true,
    constraint uq_answer_item unique (answer_key_id, item_key),
    constraint ck_answer_dimension check (dimension in
        ('ELEMENT_LABEL', 'RELATION_KEY', 'RELATION_DIRECTION', 'RELATION_MEMBER', 'BOUNDARY'))
);

create table training_attempt (
    id          uuid primary key,
    activity_id uuid        not null references teaching_activity (id),
    learner_id  uuid        not null references user_account (id),
    payload     jsonb       not null,
    revision    bigint      not null default 0,
    state       varchar(16) not null,
    created_at  timestamptz not null default now(),
    updated_at  timestamptz not null default now(),
    constraint uq_attempt unique (activity_id, learner_id),
    constraint ck_attempt_state check (state in ('DRAFT', 'SUBMITTED'))
);

create table training_snapshot (
    id             uuid primary key,
    attempt_id     uuid        not null references training_attempt (id),
    answer_key_id  uuid references answer_key_version (id),
    payload        jsonb       not null,
    content_hash   char(64)    not null,
    submitted_at   timestamptz not null default now()
);

create table training_feedback (
    id                   uuid primary key,
    training_snapshot_id uuid        not null references training_snapshot (id),
    answer_item_id       uuid        not null references answer_item (id),
    actual_value         jsonb,
    is_correct           boolean,
    difference           text        not null,
    guide_ref            text        not null,
    constraint uq_feedback_item unique (training_snapshot_id, answer_item_id)
);

create table teaching_note (
    id                  uuid primary key,
    activity_id         uuid        not null references teaching_activity (id),
    source_feedback_ids jsonb       not null,
    note_kind           varchar(24) not null,
    content             text        not null,
    created_by          uuid        not null references user_account (id),
    created_at          timestamptz not null default now(),
    constraint ck_note_kind check (note_kind in ('DIFFICULT_ITEM', 'CALIBRATION_SUGGESTION'))
);

-- ---------------------------------------------------------------- 导出与审计
create table export_record (
    id           uuid primary key,
    task_id      uuid        not null references annotation_task (id),
    snapshot_id  uuid        not null references annotation_snapshot (id),
    format       varchar(8)  not null,
    requested_by uuid        not null references user_account (id),
    state        varchar(16) not null,
    file_id      uuid references file_object (id),
    content_hash char(64),
    error_code   varchar(40),
    created_at   timestamptz not null default now(),
    constraint ck_export_format check (format in ('JSON', 'SVG')),
    constraint ck_export_state check (state in ('SUCCESS', 'FAILED')),
    constraint ck_export_success check (
        (state = 'SUCCESS' and file_id is not null and content_hash is not null)
        or (state = 'FAILED' and error_code is not null))
);

create table audit_event (
    id            uuid primary key,
    actor_id      uuid        not null references user_account (id),
    action        varchar(64) not null,
    resource_kind varchar(24) not null,
    resource_id   uuid        not null,
    operation_id  uuid,
    summary       jsonb       not null,
    occurred_at   timestamptz not null default now()
);
create index ix_audit_resource on audit_event (resource_kind, resource_id, occurred_at);
