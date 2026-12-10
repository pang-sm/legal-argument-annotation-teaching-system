-- Enforce on new inserts while retaining any preexisting historical graph evidence.
alter table relation_argument
    add constraint ck_argument_not_own_child check (child_node_id <> parent_node_id) not valid;
