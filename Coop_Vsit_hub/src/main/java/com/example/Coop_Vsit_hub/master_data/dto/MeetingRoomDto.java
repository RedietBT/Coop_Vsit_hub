package com.example.coop_vsit_hub.master_data.dto;

import com.example.coop_vsit_hub.master_data.entity.MeetingRoom;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MeetingRoomDto {
    private UUID id;
    private String name;
    private String floorLocation;
    private String department;
    private Integer capacity;
    private String imageUrl;
    private String description;
    private UUID assignedUserId;
    private String assignedUserName;
    private String contactEmail;
    private List<UUID> custodianUserIds;
    private List<Custodian> custodians;
    private String mapUrl;
    private String refreshmentOptions;
    private Boolean refreshmentsAvailable;
    private Boolean isActive;
    private Instant createdAt;

    public record Custodian(UUID id, String fullName, String email) {}

    public static MeetingRoomDto from(MeetingRoom entity) {
        if (entity == null) return null;
        return MeetingRoomDto.builder()
                .id(entity.getId())
                .name(entity.getName())
                .floorLocation(entity.getFloorLocation())
                .department(entity.getDepartment())
                .capacity(entity.getCapacity())
                .imageUrl(entity.getImageUrl())
                .description(entity.getDescription())
                .assignedUserId(entity.getAssignedUserId())
                .assignedUserName(entity.getAssignedUserName())
                .contactEmail(entity.getContactEmail())
                .mapUrl(entity.getMapUrl())
                .refreshmentOptions(entity.getRefreshmentOptions())
                .refreshmentsAvailable(entity.getRefreshmentsAvailable())
                .isActive(entity.getIsActive())
                .createdAt(entity.getCreatedAt())
                .build();
    }
}
