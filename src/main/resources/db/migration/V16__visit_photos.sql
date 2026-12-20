-- Photos a professional takes at a visit: BEFORE the work (at the door, before the start code) and AFTER it (before
-- "Finish visit"). The picture is the server's own JPEG (re-encoded without the phone's metadata, stamped along the
-- bottom); the stamp's facts sit beside it so the support team can read them without opening the picture. Only the
-- booking's customer, its professional and admins see them; VisitPhotoSweeper deletes them after
-- visit-photos.keep-days (90 by default).
create table visit_photos (
    id              text             primary key,
    booking_id      text             not null,
    occurrence_id   text             not null,
    maid_id         text             not null,
    kind            text             not null check (kind in ('BEFORE', 'AFTER')),
    size_bytes      bigint           not null,
    width           integer          not null,
    height          integer          not null,
    taken_at        timestamptz      not null,
    lat             double precision,
    lng             double precision,
    accuracy_m      double precision,
    mocked          boolean          not null default false,
    distance_m      integer,
    far             boolean          not null default false,
    device          text             not null,
    picture         bytea            not null
);
create index visit_photos_occurrence on visit_photos (occurrence_id, taken_at);
create index visit_photos_taken on visit_photos (taken_at);
