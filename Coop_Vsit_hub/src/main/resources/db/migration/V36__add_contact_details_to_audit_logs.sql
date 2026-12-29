-- Keep the acting person's contact details with each audit entry,
-- so the record stays complete if their account is later changed or removed.
ALTER TABLE audit_logs ADD COLUMN user_email VARCHAR(100);
ALTER TABLE audit_logs ADD COLUMN user_phone VARCHAR(20);

UPDATE audit_logs a
SET user_email = u.email, user_phone = u.phone_number
FROM users u
WHERE u.id = a.user_id;
