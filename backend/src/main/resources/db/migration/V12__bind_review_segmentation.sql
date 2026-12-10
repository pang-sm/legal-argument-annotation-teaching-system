-- The basis of old review rows is unknown. Leave them unbound and read-only.
alter table review_issue add column seg_version_id uuid;
alter table review_issue add foreign key (seg_version_id, task_id)
    references segmentation_version(id, task_id);
