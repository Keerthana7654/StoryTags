alter table tags add column needs_review boolean not null default false;

update tags set needs_review = true
where exists (select 1 from reports where tag_id = tags.id);

create index tags_for_review on tags(id) where needs_review;
