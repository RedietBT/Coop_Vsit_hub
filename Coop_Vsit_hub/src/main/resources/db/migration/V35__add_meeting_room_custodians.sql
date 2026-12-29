-- A meeting room can have several responsible people.
-- meeting_rooms.assigned_user_id stays as the primary one.
CREATE TABLE meeting_room_custodians (
    room_id UUID NOT NULL REFERENCES meeting_rooms(id) ON DELETE CASCADE,
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    PRIMARY KEY (room_id, user_id)
);

INSERT INTO meeting_room_custodians (room_id, user_id)
SELECT r.id, r.assigned_user_id
FROM meeting_rooms r
JOIN users u ON u.id = r.assigned_user_id;
