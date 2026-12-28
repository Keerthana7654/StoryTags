create table owners (
    id uuid primary key default gen_random_uuid(),
    digest bytea not null unique check (octet_length(digest) = 32),
    unused_since timestamptz default clock_timestamp()
);

create table tags (
    id uuid primary key default gen_random_uuid(),
    owner_id uuid not null references owners(id),
    photo boolean not null,
    state text not null check (state in ('DRAFT', 'PUBLISHED', 'DELETING')),
    created_at timestamptz not null,
    draft_until timestamptz,
    published_at timestamptz,
    charge bigint not null check (charge between 0 and 13697024),
    check (state = 'DELETING' or
        (state = 'DRAFT' and draft_until is not null and published_at is null) or
        (state = 'PUBLISHED' and published_at is not null and draft_until is null))
);
create index owner_page on tags(owner_id, id);
create index draft_cleanup on tags(state, draft_until);

create table quota (
    singleton boolean primary key default true check (singleton),
    used_bytes bigint not null check (used_bytes >= 0)
);
insert into quota(used_bytes) values (0);

create table blobs (
    tag_id uuid not null references tags(id) on delete cascade,
    kind text not null check (kind in ('meta', 'audio', 'photo')),
    bytes integer not null check (bytes between 29 and
        case kind when 'meta' then 65536 when 'photo' then 3145728 else 10485760 end),
    digest bytea not null check (octet_length(digest) = 32),
    primary key (tag_id, kind)
);

create table scans (
    tag_id uuid not null references tags(id) on delete cascade,
    day date not null,
    total bigint not null check (total > 0),
    primary key (tag_id, day)
);
create table reports (
    tag_id uuid not null references tags(id) on delete cascade,
    category text not null check (category in ('abuse', 'privacy', 'rights', 'other')),
    total bigint not null check (total > 0),
    primary key (tag_id, category)
);

-- A second object-only sweep after the maximum writer timeout catches late PUTs.
create table cleanup_rechecks (
    tag_id uuid primary key,
    due_at timestamptz not null
);
