-- Old receipts retain their original result references. New operations store their entire response
-- atomically with the mutation, including invalidation counts that cannot be recomputed on replay.
alter table operation_receipt add column response_body jsonb;
