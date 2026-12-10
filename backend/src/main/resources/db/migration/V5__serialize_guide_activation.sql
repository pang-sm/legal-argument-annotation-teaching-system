-- Multiple legacy ACTIVE rows need an administrator's decision. Flyway rolls
-- back this migration on a conflict, preserving the existing versions/bindings.
create unique index uq_guide_version_active on guide_version (state) where state = 'ACTIVE';

-- Stable even before the first version is registered or after an active row changes.
create table guide_activation_lock (
    singleton boolean primary key check (singleton)
);
insert into guide_activation_lock values (true);
