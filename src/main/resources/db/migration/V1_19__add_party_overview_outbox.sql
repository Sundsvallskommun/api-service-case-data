create table if not exists party_overview_outbox (
    id bigint not null auto_increment,
    object_type varchar(32) not null,
    object_id varchar(255) not null,
    municipality_id varchar(4) not null,
    activities json not null,
    version bigint,
    created datetime(6) not null,
    primary key (id)
) engine=InnoDB;

create index if not exists idx_party_overview_outbox_object_type_object_id on party_overview_outbox (object_type, object_id);
