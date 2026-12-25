-- Exam PDF attachments. Additive only.
CREATE TABLE IF NOT EXISTS samaj_exam_documents (
    id uuid NOT NULL,
    exam_id uuid NOT NULL,
    title character varying(255) NOT NULL,
    file_url character varying(2000) NOT NULL,
    file_name character varying(255) NOT NULL,
    size_bytes bigint,
    sort_order integer NOT NULL DEFAULT 0,
    created_at timestamp(6) with time zone,
    CONSTRAINT samaj_exam_documents_pkey PRIMARY KEY (id)
);

CREATE INDEX IF NOT EXISTS idx_samaj_exam_documents_exam ON samaj_exam_documents (exam_id, sort_order);
