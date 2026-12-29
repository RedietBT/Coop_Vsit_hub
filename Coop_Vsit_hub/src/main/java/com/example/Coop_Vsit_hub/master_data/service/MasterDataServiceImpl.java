package com.example.coop_vsit_hub.master_data.service;

import com.example.coop_vsit_hub.master_data.dto.*;
import com.example.coop_vsit_hub.master_data.entity.Department;
import com.example.coop_vsit_hub.master_data.entity.MeetingRoom;
import com.example.coop_vsit_hub.master_data.repository.DepartmentRepository;
import com.example.coop_vsit_hub.master_data.repository.MeetingRoomRepository;
import com.example.coop_vsit_hub.user_and_auth.dto.UserDetailResponse;
import com.example.coop_vsit_hub.user_and_auth.enums.RoleName;
import com.example.coop_vsit_hub.user_and_auth.model.User;
import com.example.coop_vsit_hub.user_and_auth.repository.UserRepository;
import com.example.coop_vsit_hub.room_booking_management.repository.RoomBookingRepository;
import com.example.coop_vsit_hub.visit_management.repository.VisitRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.coop_vsit_hub.notification_management.enums.NotificationType;
import com.example.coop_vsit_hub.user_and_auth.enums.AuditEventType;
import com.example.coop_vsit_hub.user_and_auth.enums.AuditStatus;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Slf4j
public class MasterDataServiceImpl implements MasterDataService {

    private final DepartmentRepository departmentRepository;
    private final MeetingRoomRepository meetingRoomRepository;
    private final UserRepository userRepository;
    private final RoomBookingRepository roomBookingRepository;
    private final VisitRepository visitRepository;
    private final com.example.coop_vsit_hub.user_and_auth.service.AuditLoggerService auditLoggerService;
    private final com.example.coop_vsit_hub.notification_management.service.NotificationService notificationService;

    @org.springframework.beans.factory.annotation.Value("${coopbank.rooms.upload-dir:uploads/rooms/}")
    private String roomsUploadDir;

    // =========================================================================
    // 1. DEPARTMENTS
    // =========================================================================

    @Override
    @Transactional(readOnly = true)
    @Cacheable(value = "departments", key = "#activeOnly")
    public List<DepartmentDto> getAllDepartments(boolean activeOnly) {
        log.info("Fetching all departments (activeOnly={})", activeOnly);
        List<Department> list = activeOnly
                ? departmentRepository.findByIsActiveTrueOrderByNameAsc()
                : departmentRepository.findAllByOrderByNameAsc();
        return list.stream().map(DepartmentDto::from).collect(Collectors.toList());
    }

    @Override
    @Transactional(readOnly = true)
    public DepartmentDto getDepartmentById(UUID id) {
        Department dept = departmentRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Department not found with ID: " + id));
        return DepartmentDto.from(dept);
    }

    @Override
    @Transactional
    @CacheEvict(value = "departments", allEntries = true)
    public DepartmentDto createDepartment(CreateDepartmentRequest request) {
        log.info("Creating department: '{}'", request.getName());

        if (departmentRepository.existsByNameIgnoreCase(request.getName().trim())) {
            throw new IllegalArgumentException("A department with name '" + request.getName() + "' already exists.");
        }

        Department department = Department.builder()
                .name(request.getName().trim())
                .code(request.getCode() != null ? request.getCode().trim().toUpperCase() : null)
                .description(request.getDescription())
                .isActive(true)
                .build();

        Department saved = departmentRepository.save(department);
        return DepartmentDto.from(saved);
    }

    @Override
    @Transactional
    @CacheEvict(value = "departments", allEntries = true)
    public DepartmentDto updateDepartment(UUID id, UpdateDepartmentRequest request) {
        log.info("Updating department ID: {}", id);

        Department dept = departmentRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Department not found with ID: " + id));

        if (departmentRepository.existsByNameIgnoreCaseAndIdNot(request.getName().trim(), id)) {
            throw new IllegalArgumentException("Another department with name '" + request.getName() + "' already exists.");
        }

        String oldName = dept.getName();
        String newName = request.getName().trim();
        if (!oldName.equals(newName)) {
            propagateDepartmentRename(oldName, newName);
        }
        dept.setName(newName);
        if (request.getCode() != null) {
            dept.setCode(request.getCode().trim().toUpperCase());
        }
        dept.setDescription(request.getDescription());
        if (request.getIsActive() != null) {
            dept.setIsActive(request.getIsActive());
        }

        Department updated = departmentRepository.save(dept);
        return DepartmentDto.from(updated);
    }

    private void propagateDepartmentRename(String oldName, String newName) {
        userRepository.findAll().stream()
                .filter(user -> user.getDepartment() != null && user.getDepartment().equalsIgnoreCase(oldName))
                .forEach(user -> user.setDepartment(newName));
        userRepository.flush();

        meetingRoomRepository.findAll().stream()
                .filter(room -> room.getDepartment() != null && room.getDepartment().equalsIgnoreCase(oldName))
                .forEach(room -> room.setDepartment(newName));
        meetingRoomRepository.flush();

        roomBookingRepository.findAll().stream()
                .filter(booking -> booking.getHostDepartment() != null && booking.getHostDepartment().equalsIgnoreCase(oldName))
                .forEach(booking -> booking.setHostDepartment(newName));
        roomBookingRepository.flush();

        visitRepository.findAll().stream()
                .filter(visit -> visit.getRequestingDepartment() != null && visit.getRequestingDepartment().equalsIgnoreCase(oldName))
                .forEach(visit -> visit.setRequestingDepartment(newName));
        visitRepository.flush();

        log.info("Propagated department rename from '{}' to '{}' across users, rooms, bookings, and visits.", oldName, newName);
    }

    @Override
    @Transactional
    @CacheEvict(value = "departments", allEntries = true)
    public void deleteDepartment(UUID id) {
        log.info("Deleting department ID: {}", id);
        Department dept = departmentRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Department not found with ID: " + id));

        boolean isAssignedToRoom = meetingRoomRepository.existsByDepartmentIgnoreCase(dept.getName());
        if (isAssignedToRoom) {
            throw new IllegalStateException("Cannot delete department '" + dept.getName() + "' because it is currently assigned to one or more meeting rooms. Please reassign the meeting rooms before deleting.");
        }
        departmentRepository.delete(dept);
    }

    // =========================================================================
    // 2. MEETING ROOMS
    // =========================================================================

    @Override
    @Transactional(readOnly = true)
    @Cacheable(value = "meeting_rooms", key = "#activeOnly")
    public List<MeetingRoomDto> getAllMeetingRooms(boolean activeOnly) {
        log.info("Fetching all meeting rooms (activeOnly={})", activeOnly);
        List<MeetingRoom> list = activeOnly
                ? meetingRoomRepository.findByIsActiveTrueOrderByNameAsc()
                : meetingRoomRepository.findAllByOrderByNameAsc();
        return list.stream().map(this::toDto).collect(Collectors.toList());
    }

    @Override
    @Transactional(readOnly = true)
    public List<MeetingRoomDto> getMeetingRoomsForUser(boolean activeOnly, User currentUser) {
        return getMeetingRooms(activeOnly, null, currentUser);
    }

    @Override
    @Transactional(readOnly = true)
    public List<MeetingRoomDto> getMeetingRooms(boolean activeOnly, String department, User currentUser) {
        if (department != null && !department.isBlank()) {
            log.info("Filtering meeting rooms by department: '{}'", department);
            List<MeetingRoom> list = activeOnly
                    ? meetingRoomRepository.findByDepartmentIgnoreCaseAndIsActiveTrueOrderByNameAsc(department.trim())
                    : meetingRoomRepository.findByDepartmentIgnoreCaseOrderByNameAsc(department.trim());
            return list.stream().map(this::toDto).collect(Collectors.toList());
        }
        return getAllMeetingRooms(activeOnly);
    }

    @Override
    @Transactional(readOnly = true)
    public MeetingRoomDto getMeetingRoomById(UUID id) {
        MeetingRoom room = meetingRoomRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Meeting room not found with ID: " + id));
        return toDto(room);
    }

    @Override
    @Transactional
    @CacheEvict(value = "meeting_rooms", allEntries = true)
    public MeetingRoomDto createMeetingRoom(CreateMeetingRoomRequest request) {
        return createMeetingRoom(request, null);
    }

    @Override
    @Transactional
    @CacheEvict(value = "meeting_rooms", allEntries = true)
    public MeetingRoomDto createMeetingRoom(CreateMeetingRoomRequest request, User currentUser) {
        log.info("Creating meeting room: '{}' (by user: {})", request.getName(), currentUser != null ? currentUser.getUsername() : "system");

        if (currentUser != null && isSecretary(currentUser)) {
            String userDept = currentUser.getDepartment();
            if (userDept != null && !userDept.isBlank()) {
                request.setDepartment(userDept.trim());
            } else {
                throw new IllegalArgumentException("Secretary user does not have an assigned department in Visit Hub.");
            }
        }

        if (meetingRoomRepository.existsByNameIgnoreCase(request.getName().trim())) {
            throw new IllegalArgumentException("A meeting room with name '" + request.getName() + "' already exists.");
        }

        UUID assignedUserId = request.getAssignedUserId();
        String assignedUserName = request.getAssignedUserName();
        String contactEmail = request.getContactEmail() != null && !request.getContactEmail().isBlank()
                ? request.getContactEmail().trim() : null;

        if (assignedUserId != null) {
            var userOpt = userRepository.findById(assignedUserId);
            if (userOpt.isPresent()) {
                var u = userOpt.get();
                if (assignedUserName == null || assignedUserName.isBlank()) {
                    assignedUserName = u.getFullName();
                }
                if (contactEmail == null || contactEmail.isBlank()) {
                    contactEmail = u.getEmail();
                }
            }
        } else if (contactEmail != null) {
            var userOpt = userRepository.findByEmailIgnoreCase(contactEmail);
            if (userOpt.isPresent()) {
                assignedUserId = userOpt.get().getId();
                assignedUserName = userOpt.get().getFullName();
            }
        }

        MeetingRoom room = MeetingRoom.builder()
                .name(request.getName().trim())
                .floorLocation(request.getFloorLocation())
                .department(request.getDepartment())
                .capacity(request.getCapacity() != null ? request.getCapacity() : 10)
                .imageUrl(request.getImageUrl())
                .description(request.getDescription())
                .assignedUserId(assignedUserId)
                .assignedUserName(assignedUserName)
                .contactEmail(contactEmail)
                .mapUrl(cleanMapUrl(request.getMapUrl()))
                .refreshmentOptions(request.getRefreshmentOptions())
                .refreshmentsAvailable(Boolean.TRUE.equals(request.getRefreshmentsAvailable()))
                .isActive(true)
                .build();

        if (request.getCustodianUserIds() != null) {
            applyCustodians(room, request.getCustodianUserIds(), contactEmail);
        } else if (assignedUserId != null) {
            room.getCustodianUserIds().add(assignedUserId);
        }

        MeetingRoom saved = meetingRoomRepository.save(room);
        recordRoomChange(AuditEventType.MEETING_ROOM_CREATED, "created", saved, saved.allCustodianIds(),
                List.of("Custodians: " + names(saved.allCustodianIds())), currentUser);
        return toDto(saved);
    }

    @Override
    @Transactional
    @CacheEvict(value = "meeting_rooms", allEntries = true)
    public MeetingRoomDto updateMeetingRoom(UUID id, UpdateMeetingRoomRequest request) {
        return updateMeetingRoom(id, request, null);
    }

    @Override
    @Transactional
    @CacheEvict(value = "meeting_rooms", allEntries = true)
    public MeetingRoomDto updateMeetingRoom(UUID id, UpdateMeetingRoomRequest request, User currentUser) {
        log.info("Updating meeting room ID: {} (by user: {})", id, currentUser != null ? currentUser.getUsername() : "system");

        MeetingRoom room = meetingRoomRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Meeting room not found with ID: " + id));

        if (currentUser != null && isSecretary(currentUser)) {
            String userDept = currentUser.getDepartment();
            if (userDept != null && !userDept.isBlank()) {
                if (room.getDepartment() != null && !room.getDepartment().equalsIgnoreCase(userDept.trim())) {
                    throw new org.springframework.security.access.AccessDeniedException(
                            "Access Denied: Secretaries can only update meeting rooms assigned to their department ('" + userDept + "').");
                }
                request.setDepartment(userDept.trim());
            }
        }

        if (meetingRoomRepository.existsByNameIgnoreCaseAndIdNot(request.getName().trim(), id)) {
            throw new IllegalArgumentException("Another meeting room with name '" + request.getName() + "' already exists.");
        }

        Map<String, String> before = describe(room);
        Set<UUID> previousCustodians = room.allCustodianIds();

        room.setName(request.getName().trim());
        room.setFloorLocation(request.getFloorLocation());
        if (request.getDepartment() != null) {
            room.setDepartment(request.getDepartment());
        }
        if (request.getCapacity() != null) {
            room.setCapacity(request.getCapacity());
        }
        if (request.getImageUrl() != null) {
            room.setImageUrl(request.getImageUrl());
        }
        room.setDescription(request.getDescription());
        room.setMapUrl(cleanMapUrl(request.getMapUrl()));

        // Handle assigned custodians & contact email
        if (request.getCustodianUserIds() != null) {
            applyCustodians(room, request.getCustodianUserIds(), request.getContactEmail());
        } else {
        if (request.getAssignedUserId() != null) {
            room.setAssignedUserId(request.getAssignedUserId());
            var userOpt = userRepository.findById(request.getAssignedUserId());
            if (userOpt.isPresent()) {
                var u = userOpt.get();
                room.setAssignedUserName(request.getAssignedUserName() != null && !request.getAssignedUserName().isBlank()
                        ? request.getAssignedUserName().trim() : u.getFullName());
                if (request.getContactEmail() == null || request.getContactEmail().isBlank()) {
                    room.setContactEmail(u.getEmail());
                } else {
                    room.setContactEmail(request.getContactEmail().trim());
                }
            } else if (request.getAssignedUserName() != null) {
                room.setAssignedUserName(request.getAssignedUserName().trim());
            }
        } else if (request.getAssignedUserName() != null && request.getAssignedUserName().isBlank()) {
            room.setAssignedUserId(null);
            room.setAssignedUserName(null);
        }

        if (request.getContactEmail() != null) {
            if (request.getContactEmail().isBlank()) {
                room.setContactEmail(null);
                if (request.getAssignedUserId() == null) {
                    room.setAssignedUserId(null);
                    room.setAssignedUserName(null);
                }
            } else {
                room.setContactEmail(request.getContactEmail().trim());
                if (room.getAssignedUserId() == null) {
                    userRepository.findByEmailIgnoreCase(request.getContactEmail().trim()).ifPresent(u -> {
                        room.setAssignedUserId(u.getId());
                        room.setAssignedUserName(u.getFullName());
                    });
                }
            }
        }
        // A client that only knows about one custodian replaces the previous primary one
        UUID primary = room.getAssignedUserId();
        previousCustodians.stream().findFirst()
                .filter(old -> !old.equals(primary))
                .ifPresent(room.getCustodianUserIds()::remove);
        if (primary != null) room.getCustodianUserIds().add(primary);
        }

        if (request.getRefreshmentOptions() != null) {
            room.setRefreshmentOptions(request.getRefreshmentOptions());
        }
        if (request.getRefreshmentsAvailable() != null) {
            room.setRefreshmentsAvailable(request.getRefreshmentsAvailable());
        }

        if (request.getIsActive() != null) {
            room.setIsActive(request.getIsActive());
        }

        MeetingRoom updated = meetingRoomRepository.save(room);
        Map<String, String> after = describe(updated);
        List<String> changes = after.keySet().stream()
                .filter(label -> !Objects.equals(before.get(label), after.get(label)))
                .map(label -> label + ": " + before.get(label) + " → " + after.get(label))
                .toList();
        if (!changes.isEmpty()) {
            // Tell removed people as well as current ones
            Set<UUID> affected = new LinkedHashSet<>(previousCustodians);
            affected.addAll(updated.allCustodianIds());
            recordRoomChange(AuditEventType.MEETING_ROOM_UPDATED, "updated", updated, affected, changes, currentUser);
        }
        return toDto(updated);
    }

    @Override
    @Transactional
    @CacheEvict(value = "meeting_rooms", allEntries = true)
    public MeetingRoomDto uploadRoomImage(UUID id, org.springframework.web.multipart.MultipartFile file) {
        return uploadRoomImage(id, file, null);
    }

    @Override
    @Transactional
    @CacheEvict(value = "meeting_rooms", allEntries = true)
    public MeetingRoomDto uploadRoomImage(UUID id, org.springframework.web.multipart.MultipartFile file, User currentUser) {
        log.info("Uploading image for meeting room ID: {} (by user: {})", id, currentUser != null ? currentUser.getUsername() : "system");

        MeetingRoom room = meetingRoomRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Meeting room not found with ID: " + id));

        // Enforce department ownership for Secretaries
        if (currentUser != null && isSecretary(currentUser)) {
            String userDept = currentUser.getDepartment();
            if (userDept != null && !userDept.isBlank()) {
                if (room.getDepartment() != null && !room.getDepartment().equalsIgnoreCase(userDept.trim())) {
                    throw new org.springframework.security.access.AccessDeniedException(
                            "Access Denied: Secretaries can only upload photos for meeting rooms assigned to their department ('" + userDept + "').");
                }
            }
        }

        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("Uploaded image file cannot be empty.");
        }

        // Limit file size to 15MB (supports raw smartphone camera captures)
        if (file.getSize() > 15 * 1024 * 1024) {
            throw new IllegalArgumentException("Image file size exceeds 15MB limit. Please upload a photo smaller than 15MB.");
        }

        String originalFilename = file.getOriginalFilename();
        String extension = "";
        if (originalFilename != null && originalFilename.contains(".")) {
            extension = originalFilename.substring(originalFilename.lastIndexOf(".") + 1).toLowerCase();
        } else if (file.getContentType() != null) {
            if (file.getContentType().contains("png")) extension = "png";
            else if (file.getContentType().contains("webp")) extension = "webp";
            else extension = "jpg";
        }

        java.util.Set<String> allowedExtensions = java.util.Set.of("jpg", "jpeg", "png", "webp", "jfif", "heic", "heif", "svg");
        if (!allowedExtensions.contains(extension)) {
            throw new IllegalArgumentException("Invalid image format '." + extension + "'. Allowed formats: JPG, JPEG, PNG, WEBP, JFIF, HEIC, SVG.");
        }

        try {
            // Save file in configurable uploads directory
            String uploadBase = (roomsUploadDir != null && !roomsUploadDir.isBlank()) ? roomsUploadDir : "uploads/rooms/";
            java.nio.file.Path uploadPath = java.nio.file.Paths.get(uploadBase).toAbsolutePath().normalize();
            java.io.File directory = uploadPath.toFile();
            if (!directory.exists()) {
                directory.mkdirs();
            }

            String filename = "room_" + id + "_" + System.currentTimeMillis() + "." + extension;
            java.nio.file.Path targetPath = uploadPath.resolve(filename).normalize();
            java.nio.file.Files.copy(file.getInputStream(), targetPath, java.nio.file.StandardCopyOption.REPLACE_EXISTING);

            // Mirror uploaded photo to frontend public/rooms and classpath static/rooms for immediate dev/test rendering
            for (String mirrorDir : java.util.List.of(
                    "../Coop_Vsit_hub_frontend/public/rooms",
                    "Coop_Vsit_hub_frontend/public/rooms",
                    "src/main/resources/static/rooms"
            )) {
                try {
                    java.nio.file.Path mPath = java.nio.file.Paths.get(mirrorDir).toAbsolutePath().normalize();
                    if (java.nio.file.Files.isDirectory(mPath)) {
                        java.nio.file.Files.copy(targetPath, mPath.resolve(filename), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                        log.info("Mirrored room image to: {}", mPath.resolve(filename));
                    }
                } catch (Exception mirrorEx) {
                    log.debug("Mirroring room photo skipped for {}: {}", mirrorDir, mirrorEx.getMessage());
                }
            }

            // Standardize URL to /rooms/{filename} (which is served by WebMvc static handler and Vite proxy)
            String fileUrl = "/rooms/" + filename;
            room.setImageUrl(fileUrl);

            MeetingRoom saved = meetingRoomRepository.save(room);
            log.info("Room image saved successfully: {} -> {}", fileUrl, targetPath);
            recordRoomChange(AuditEventType.MEETING_ROOM_UPDATED, "updated", saved, saved.allCustodianIds(),
                    List.of("Photo: replaced"), currentUser);
            return toDto(saved);
        } catch (Exception e) {
            log.error("Failed to upload room image: {}", e.getMessage(), e);
            throw new IllegalStateException("Failed to store room image: " + e.getMessage());
        }
    }

    @Override
    @Transactional
    @CacheEvict(value = "meeting_rooms", allEntries = true)
    public void deleteMeetingRoom(UUID id) {
        deleteMeetingRoom(id, null);
    }

    @Override
    @Transactional
    @CacheEvict(value = "meeting_rooms", allEntries = true)
    public void deleteMeetingRoom(UUID id, User currentUser) {
        log.info("Deleting meeting room ID: {} (by user: {})", id, currentUser != null ? currentUser.getUsername() : "system");
        MeetingRoom room = meetingRoomRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Meeting room not found with ID: " + id));

        if (currentUser != null && isSecretary(currentUser)) {
            String userDept = currentUser.getDepartment();
            if (userDept != null && !userDept.isBlank()) {
                if (room.getDepartment() != null && !room.getDepartment().equalsIgnoreCase(userDept.trim())) {
                    throw new org.springframework.security.access.AccessDeniedException(
                            "Access Denied: Secretaries can only delete meeting rooms assigned to their department ('" + userDept + "').");
                }
            }
        }
        Set<UUID> custodians = room.allCustodianIds();
        meetingRoomRepository.delete(room);
        recordRoomChange(AuditEventType.MEETING_ROOM_DELETED, "deleted", room, custodians,
                List.of("Status: room removed"), currentUser);
    }

    @Override
    @Transactional(readOnly = true)
    public List<UserDetailResponse> getEligibleCustodians(String department) {
        log.info("Fetching eligible room custodians (department filter: '{}')", department);

        List<User> users = userRepository.findAll().stream()
                .filter(u -> u.isEnabled() && u.isAccountNonLocked())
                .filter(u -> {
                    if (department == null || department.isBlank()) {
                        return true;
                    }
                    String targetDept = department.trim();
                    boolean isGlobalAdmin = u.getRoles() != null && u.getRoles().stream().anyMatch(r ->
                            r.getName() == RoleName.ROLE_ADMIN || r.getName() == RoleName.ROLE_DIRECTOR);
                    if (isGlobalAdmin) {
                        return true;
                    }
                    return u.getDepartment() != null && u.getDepartment().trim().equalsIgnoreCase(targetDept);
                })
                .sorted((a, b) -> {
                    String nameA = a.getFullName() != null && !a.getFullName().isBlank() ? a.getFullName() : a.getUsername();
                    String nameB = b.getFullName() != null && !b.getFullName().isBlank() ? b.getFullName() : b.getUsername();
                    return nameA.compareToIgnoreCase(nameB);
                })
                .toList();

        return users.stream().map(UserDetailResponse::from).toList();
    }

    private MeetingRoomDto toDto(MeetingRoom room) {
        MeetingRoomDto dto = MeetingRoomDto.from(room);
        dto.setCustodianUserIds(List.copyOf(room.allCustodianIds()));
        dto.setCustodians(findUsers(room.allCustodianIds()).stream()
                .map(u -> new MeetingRoomDto.Custodian(u.getId(), u.getFullName(), u.getEmail()))
                .toList());
        return dto;
    }

    /** Users for the given IDs, keeping the order of the IDs. */
    private List<User> findUsers(Collection<UUID> ids) {
        return ids.stream().map(userRepository::findById).flatMap(Optional::stream).toList();
    }

    private String names(Collection<UUID> ids) {
        String joined = findUsers(ids).stream().map(this::nameAndContact).sorted().collect(Collectors.joining(", "));
        return joined.isEmpty() ? "none" : joined;
    }

    private String nameAndContact(User user) {
        String phone = user.getPhoneNumber();
        return user.getFullName() + " <" + user.getEmail()
                + (phone == null || phone.isBlank() ? "" : ", " + phone.trim()) + ">";
    }

    private void applyCustodians(MeetingRoom room, List<UUID> requestedIds, String requestedContactEmail) {
        Set<UUID> ids = requestedIds.stream().filter(Objects::nonNull)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        List<User> users = findUsers(ids);
        if (users.size() != ids.size()) {
            throw new IllegalArgumentException("One of the selected custodians no longer exists. Please refresh and try again.");
        }
        List<String> removedEmails = findUsers(room.allCustodianIds()).stream()
                .filter(u -> !ids.contains(u.getId()))
                .map(u -> u.getEmail().toLowerCase())
                .toList();

        // Rooms set up with a typed name and no linked account keep that name
        String typedName = room.allCustodianIds().isEmpty() ? room.getAssignedUserName() : null;
        User primary = users.stream().filter(u -> u.getId().equals(room.getAssignedUserId())).findFirst()
                .orElse(users.isEmpty() ? null : users.get(0));
        room.getCustodianUserIds().clear();
        room.getCustodianUserIds().addAll(ids);
        room.setAssignedUserId(primary != null ? primary.getId() : null);
        room.setAssignedUserName(primary != null ? primary.getFullName() : typedName);

        // A shared mailbox is kept; a removed person's address is not
        String contact = requestedContactEmail == null ? "" : requestedContactEmail.trim();
        if (contact.isEmpty() || removedEmails.contains(contact.toLowerCase())) {
            contact = primary != null ? primary.getEmail() : null;
        }
        room.setContactEmail(contact);
    }

    /** The editable fields of a room, labelled for the change log. */
    private Map<String, String> describe(MeetingRoom room) {
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("Name", show(room.getName()));
        fields.put("Floor / location", show(room.getFloorLocation()));
        fields.put("Department", show(room.getDepartment()));
        fields.put("Capacity", show(room.getCapacity()));
        fields.put("Description", show(room.getDescription()));
        fields.put("Map link", show(room.getMapUrl()));
        fields.put("Photo", show(room.getImageUrl()));
        fields.put("Custodians", names(room.allCustodianIds()));
        fields.put("Contact email", show(room.getContactEmail()));
        fields.put("Refreshments", show(room.getRefreshmentOptions()));
        fields.put("Refreshments available", Boolean.TRUE.equals(room.getRefreshmentsAvailable()) ? "yes" : "no");
        fields.put("Active", Boolean.TRUE.equals(room.getIsActive()) ? "yes" : "no");
        return fields;
    }

    private static String show(Object value) {
        return value == null || value.toString().isBlank() ? "none" : value.toString().replaceAll("\\s+", " ").trim();
    }

    /** Writes who changed what to the audit log and tells the other people responsible for the room. */
    private void recordRoomChange(AuditEventType type, String action, MeetingRoom room, Set<UUID> notifyIds,
                                  List<String> changes, User actor) {
        String actorName = actor != null ? nameAndContact(actor) : "System";
        auditLoggerService.logEvent(actor, actor != null ? actor.getUsername() : "system", type, AuditStatus.SUCCESS,
                "SYSTEM", "ROOM_MODULE",
                "Meeting room '" + room.getName() + "' " + action + " by " + actorName + ". " + String.join("; ", changes));

        String title = "Meeting room " + action + ": " + room.getName();
        if (title.length() > 150) title = title.substring(0, 150);
        String message = "Room: " + room.getName() + "\nChanged by: " + actorName + "\n" + String.join("\n", changes);
        for (User user : findUsers(notifyIds)) {
            if (user.isEnabled() && (actor == null || !user.getId().equals(actor.getId()))) {
                notificationService.notifyUser(user, title, message, NotificationType.SYSTEM_ALERT,
                        room.getId(), null, true);
            }
        }
    }

    /** Accepts only http(s) links so a map link can never carry a script. */
    private String cleanMapUrl(String url) {
        if (url == null || url.isBlank()) return null;
        String u = url.trim();
        String lower = u.toLowerCase();
        if (!(lower.startsWith("https://") || lower.startsWith("http://"))) {
            throw new IllegalArgumentException("Map link must start with http:// or https://");
        }
        return u;
    }

    private boolean isSecretary(User user) {
        return user.getRoles() != null && user.getRoles().stream()
                .anyMatch(r -> r.getName() == RoleName.ROLE_SECRETARY);
    }
}
