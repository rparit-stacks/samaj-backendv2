-- Additive only: WhatsApp number on the profile, plus new tables for education and exam interests.
ALTER TABLE samaj_user_profiles ADD COLUMN IF NOT EXISTS whatsapp_number varchar(32);

CREATE TABLE IF NOT EXISTS samaj_user_education (
    id uuid PRIMARY KEY,
    user_id uuid NOT NULL,
    level varchar(32) NOT NULL,
    degree varchar(255) NOT NULL,
    field_of_study varchar(255),
    institution varchar(255),
    year_of_passing integer,
    grade varchar(64),
    created_at timestamp(6) with time zone,
    updated_at timestamp(6) with time zone
);
CREATE INDEX IF NOT EXISTS idx_user_education_user ON samaj_user_education (user_id);

CREATE TABLE IF NOT EXISTS samaj_user_exam_interest (
    id uuid PRIMARY KEY,
    user_id uuid NOT NULL,
    exam_id uuid,
    exam_name varchar(255) NOT NULL,
    target_year integer,
    status varchar(16) NOT NULL,
    created_at timestamp(6) with time zone
);
CREATE INDEX IF NOT EXISTS idx_user_exam_interest_user ON samaj_user_exam_interest (user_id);
