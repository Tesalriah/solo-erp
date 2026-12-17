ALTER TABLE integration_outbox
    ADD KEY ix_outbox_event_status (event_type, status);
