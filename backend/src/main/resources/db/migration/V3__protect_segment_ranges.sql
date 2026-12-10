-- int4range uses Unicode code-point offsets (not byte or UTF-16 indexes).
-- btree_gist ships with PostgreSQL 16. Migration fails explicitly if unavailable.
create extension if not exists btree_gist;
alter table segment add constraint ex_segment_nonoverlap
    exclude using gist (seg_version_id with =, int4range(start_cp, end_cp, '[)') with &&);

create function check_segment_text_bounds() returns trigger language plpgsql as $$
declare reason_text text;
begin
    select substring(r.frozen_text from s.start_cp + 1 for s.end_cp - s.start_cp)
        into reason_text from segmentation_version v
        join reason_scope s on s.id=v.scope_id
        join document_revision r on r.id=s.document_revision_id
        where v.id=new.seg_version_id;
    if new.end_cp > char_length(reason_text)
        or new.quote_text is distinct from substring(reason_text from new.start_cp + 1 for new.end_cp - new.start_cp) then
        raise exception 'segment range or quote does not match its frozen reason scope' using errcode='23514';
    end if;
    return new;
end $$;
create trigger segment_text_bounds before insert or update on segment
    for each row execute function check_segment_text_bounds();

create function protect_fixed_segments() returns trigger language plpgsql as $$
begin
    if exists(select 1 from segmentation_version where id=old.seg_version_id
        and (kind='UNIFIED' or state='SUBMITTED')) then
        raise exception 'submitted or unified segments are immutable' using errcode='23514';
    end if;
    if tg_op='DELETE' then return old; end if;
    return new;
end $$;
create trigger fixed_segment_mutation before update or delete on segment
    for each row execute function protect_fixed_segments();
