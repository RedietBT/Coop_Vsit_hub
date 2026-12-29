package com.example.coop_vsit_hub.master_data.entity;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;

@Entity
@Table(name = "meeting_rooms")
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MeetingRoom {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "name", nullable = false, unique = true, length = 150)
    private String name;

    @Column(name = "floor_location", length = 100)
    private String floorLocation;

    @Column(name = "department", length = 100)
    private String department;

    @Builder.Default
    @Column(name = "capacity", nullable = false)
    private Integer capacity = 10;

    @Column(name = "image_url", columnDefinition = "TEXT")
    private String imageUrl;

    @Column(name = "description", columnDefinition = "TEXT")
    private String description;

    /**
     * Assigned custodian user ID from the system users table.
     */
    @Column(name = "assigned_user_id")
    private UUID assignedUserId;

    /**
     * Cached display name of the assigned room custodian.
     */
    @Column(name = "assigned_user_name", length = 150)
    private String assignedUserName;

    /**
     * Everyone responsible for this room. assignedUserId is the primary one among them.
     */
    @Builder.Default
    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "meeting_room_custodians", joinColumns = @JoinColumn(name = "room_id"))
    @Column(name = "user_id", nullable = false)
    private Set<UUID> custodianUserIds = new LinkedHashSet<>();

    /** All responsible user IDs, including the primary one. */
    public Set<UUID> allCustodianIds() {
        Set<UUID> ids = new LinkedHashSet<>();
        if (assignedUserId != null) ids.add(assignedUserId);
        if (custodianUserIds != null) ids.addAll(custodianUserIds);
        return ids;
    }

    /**
     * Designated department contact who receives booking/cancellation notifications
     * for this room and has authority to cancel meetings.
     */
    /** Optional Google Maps link to the room / building. */
    @Column(name = "map_url", columnDefinition = "TEXT")
    private String mapUrl;

    @Column(name = "contact_email", length = 200)
    private String contactEmail;

    @Column(name = "refreshment_options", columnDefinition = "TEXT")
    private String refreshmentOptions;

    @Builder.Default
    @Column(name = "refreshments_available", nullable = false)
    private Boolean refreshmentsAvailable = false;

    @Builder.Default
    @Column(name = "is_active", nullable = false)
    private Boolean isActive = true;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;
}
