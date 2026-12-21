package com.automation.demo.service;

import com.automation.demo.appium.AppiumDriverManager;
import com.automation.demo.config.AppiumProperties;
import com.automation.demo.entity.*;
import com.automation.demo.repository.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ParameterizedPreparedStatementSetter;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class TargetUploadServiceTest {

    @Mock
    private PlacementRepository placementRepository;
    @Mock
    private DemoDeviceRepository deviceRepository;
    @Mock
    private IgAccountRepository accountRepository;
    @Mock
    private TargetTaskRepository taskRepository;
    @Mock
    private AssignmentHistoryRepository historyRepository;
    @Mock
    private InstagramBotService botService;
    @Mock
    private AppiumDriverManager driverManager;
    @Mock
    private JdbcTemplate jdbcTemplate;

    private TargetUploadService targetUploadService;

    @BeforeEach
    void setUp() {
        AppiumProperties props = new AppiumProperties();
        PlacementService placementService = new PlacementService(
                placementRepository, deviceRepository, accountRepository,
                taskRepository, historyRepository, botService, driverManager, props);
        targetUploadService = new TargetUploadService(
                placementService, placementRepository, accountRepository, taskRepository, jdbcTemplate);
    }

    @Test
    @SuppressWarnings("unchecked")
    void uploadCsvClassifiesAcceptedDuplicatesCancelledReactivationAndRejected() {
        Placement p1 = Placement.builder()
                .id(10L).placementName("202-A1").classCode("202").rowLetter("A").slotNumber((short) 1).build();
        IgAccount acc = IgAccount.builder()
                .id(30L).username("mohd_shahvez").placement(p1).healthStatus(AccountHealthStatus.WORKING).build();

        when(placementRepository.findByPlacementNameIgnoreCase("202-A1")).thenReturn(Optional.of(p1));
        when(accountRepository.findByPlacementId(10L)).thenReturn(Optional.of(acc));

        TargetTask doneTask = TargetTask.builder()
                .id(1L).account(acc).targetUsername("nasa").status(TaskStatus.FOLLOW_SUCCESSFULLY).build();
        TargetTask cancelledTask = TargetTask.builder()
                .id(2L).account(acc).targetUsername("google").status(TaskStatus.CANCELLED).build();

        when(taskRepository.findByAccountIdAndTargetUsernameIn(eq(30L), any()))
                .thenReturn(List.of(doneTask, cancelledTask));
        when(jdbcTemplate.batchUpdate(anyString(), anyList(), anyInt(), any(ParameterizedPreparedStatementSetter.class)))
                .thenReturn(new int[][]{{1, 1}});

        String csv = """
                placement,target_username
                202-A1,natgeo
                202-A1,nasa
                202-A1,google
                202-Z9,instagram
                """;
        MockMultipartFile file = new MockMultipartFile(
                "file", "targets.csv", "text/csv", csv.getBytes(StandardCharsets.UTF_8));

        TargetUploadService.UploadSummary summary = targetUploadService.uploadCsv(file);

        assertEquals(2, summary.acceptedCount()); // natgeo (NEW) + google (REACTIVATED_FROM_CANCELLED)
        assertEquals(1, summary.duplicateCount()); // nasa (already FOLLOW_SUCCESSFULLY)
        assertEquals(1, summary.rejectedCount());  // 202-Z9 (invalid placement)
        assertEquals("Invalid placement format or unbound account", summary.rejected().getFirst().reason());
        verify(jdbcTemplate, times(1)).batchUpdate(anyString(), argThat(list -> list.size() == 2), eq(500),
                any(ParameterizedPreparedStatementSetter.class));
    }

    @Test
    void seedScopedWithoutPlacementOrAccountThrows400() {
        var req = new TargetUploadService.ScopedSeedRequest(null, null, List.of("natgeo"));
        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> targetUploadService.seedScoped(req));
        assertEquals(400, ex.getStatusCode().value());
    }

    @Test
    void retryFailedResetsOnlyFailedTasksForAccount() {
        Placement p1 = Placement.builder()
                .id(10L).placementName("202-A1").classCode("202").rowLetter("A").slotNumber((short) 1).build();
        IgAccount acc = IgAccount.builder()
                .id(30L).username("mohd_shahvez").placement(p1).healthStatus(AccountHealthStatus.WORKING).build();

        when(placementRepository.findByPlacementNameIgnoreCase("202-A1")).thenReturn(Optional.of(p1));
        when(accountRepository.findByPlacementId(10L)).thenReturn(Optional.of(acc));
        when(taskRepository.retryFailedByAccountId(eq(30L), any())).thenReturn(4);

        var resp = targetUploadService.retryFailed(new TargetUploadService.RetryRequest("202-A1", null, null));
        assertEquals(4, resp.get("retriedCount"));
        verify(taskRepository).retryFailedByAccountId(eq(30L), any());
    }
}
