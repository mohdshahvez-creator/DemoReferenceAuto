package com.automation.demo.service;

import com.automation.demo.appium.AppiumDriverManager;
import com.automation.demo.config.AppiumProperties;
import com.automation.demo.entity.*;
import com.automation.demo.repository.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class PlacementServiceTest {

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

    private PlacementService placementService;

    @BeforeEach
    void setUp() {
        AppiumProperties props = new AppiumProperties();
        props.setStaleThresholdMinutes(15);
        placementService = new PlacementService(
                placementRepository,
                deviceRepository,
                accountRepository,
                taskRepository,
                historyRepository,
                botService,
                driverManager,
                props
        );
    }

    @Test
    void invalidPlacementFormatThrows400() {
        ResponseStatusException ex1 = assertThrows(ResponseStatusException.class,
                () -> placementService.parsePlacementName("202-F1"));
        assertEquals(400, ex1.getStatusCode().value());

        ResponseStatusException ex2 = assertThrows(ResponseStatusException.class,
                () -> placementService.parsePlacementName("202-A6"));
        assertEquals(400, ex2.getStatusCode().value());
    }

    @Test
    void bindCreatesHistoryWithAuthenticatedChangedBy() {
        Placement p = Placement.builder()
                .id(10L).placementName("202-A1").classCode("202").rowLetter("A").slotNumber((short) 1).build();
        DemoDevice d = DemoDevice.builder().id(20L).udid("bxwer12wsa34").deviceName("Oneplus12R").build();
        IgAccount a = IgAccount.builder().id(30L).username("mohd_shahvez").healthStatus(AccountHealthStatus.WORKING).build();

        when(placementRepository.findByClassCodeAndRowLetterAndSlotNumber("202", "A", (short) 1))
                .thenReturn(Optional.of(p));
        when(deviceRepository.findByUdid("bxwer12wsa34")).thenReturn(Optional.of(d));
        when(accountRepository.findByUsernameIgnoreCase("mohd_shahvez")).thenReturn(Optional.of(a));
        when(accountRepository.findByPlacementId(10L)).thenReturn(Optional.empty(), Optional.of(a));

        var req = new PlacementService.BindPlacementRequest(
                "202-A1", "bxwer12wsa34", "Oneplus12R", "mohd_shahvez", 20, "Initial setup");

        var resp = placementService.bind(req, "admin1");

        assertEquals("202-A1", resp.placementName());
        assertEquals(0, resp.cancelledPreviousTasks());

        ArgumentCaptor<AssignmentHistory> historyCaptor = ArgumentCaptor.forClass(AssignmentHistory.class);
        verify(historyRepository, times(2)).save(historyCaptor.capture());
        List<AssignmentHistory> entries = historyCaptor.getAllValues();
        assertTrue(entries.stream().allMatch(h -> "admin1".equals(h.getChangedBy())));
    }

    @Test
    void movingAccountToAnotherPlacementKeepsTasks() {
        Placement p1 = Placement.builder()
                .id(10L).placementName("202-A1").classCode("202").rowLetter("A").slotNumber((short) 1).build();
        Placement p2 = Placement.builder()
                .id(11L).placementName("202-A2").classCode("202").rowLetter("A").slotNumber((short) 2).build();
        IgAccount account = IgAccount.builder()
                .id(30L).username("mohd_shahvez").placement(p1).healthStatus(AccountHealthStatus.WORKING).build();

        when(placementRepository.findByClassCodeAndRowLetterAndSlotNumber("202", "A", (short) 2))
                .thenReturn(Optional.of(p2));
        when(accountRepository.findByUsernameIgnoreCase("mohd_shahvez")).thenReturn(Optional.of(account));
        when(accountRepository.findByPlacementId(11L)).thenReturn(Optional.empty(), Optional.of(account));

        var req = new PlacementService.BindPlacementRequest("202-A2", null, null, "mohd_shahvez", null, null);
        var resp = placementService.bind(req, "admin1");

        assertEquals(0, resp.cancelledPreviousTasks());
        verify(taskRepository, never()).cancelPendingAndStaleTasks(any(), any(), any());

        ArgumentCaptor<AssignmentHistory> captor = ArgumentCaptor.forClass(AssignmentHistory.class);
        verify(historyRepository).save(captor.capture());
        assertEquals("MOVE", captor.getValue().getReason());
        assertEquals(p1, captor.getValue().getFromPlacement());
        assertEquals(p2, captor.getValue().getToPlacement());
    }

    @Test
    void replacingAccountOnPlacementCancelsOldAccountTasks() {
        Placement p1 = Placement.builder()
                .id(10L).placementName("202-A1").classCode("202").rowLetter("A").slotNumber((short) 1).build();
        IgAccount oldAcc = IgAccount.builder()
                .id(30L).username("old_acc").placement(p1).healthStatus(AccountHealthStatus.WORKING).build();
        IgAccount newAcc = IgAccount.builder()
                .id(31L).username("new_acc").healthStatus(AccountHealthStatus.WORKING).build();

        when(placementRepository.findByClassCodeAndRowLetterAndSlotNumber("202", "A", (short) 1))
                .thenReturn(Optional.of(p1));
        when(accountRepository.findByUsernameIgnoreCase("new_acc")).thenReturn(Optional.of(newAcc));
        when(accountRepository.findByPlacementId(10L)).thenReturn(Optional.of(oldAcc), Optional.of(newAcc));
        when(taskRepository.cancelPendingAndStaleTasks(eq(30L), any(), any())).thenReturn(5);

        var req = new PlacementService.BindPlacementRequest("202-A1", null, null, "new_acc", null, null);
        var resp = placementService.bind(req, "admin1");

        assertEquals(5, resp.cancelledPreviousTasks());
        verify(taskRepository).cancelPendingAndStaleTasks(eq(30L), any(), any());
    }

    @Test
    void unbindingAccountCancelsTasks() {
        Placement p1 = Placement.builder()
                .id(10L).placementName("202-A1").classCode("202").rowLetter("A").slotNumber((short) 1).build();
        IgAccount acc = IgAccount.builder()
                .id(30L).username("mohd_shahvez").placement(p1).healthStatus(AccountHealthStatus.WORKING).build();

        when(placementRepository.findByPlacementNameIgnoreCase("202-A1")).thenReturn(Optional.of(p1));
        when(accountRepository.findByPlacementId(10L)).thenReturn(Optional.of(acc), Optional.empty());
        when(taskRepository.cancelPendingAndStaleTasks(eq(30L), any(), any())).thenReturn(3);

        var req = new PlacementService.UnbindPlacementRequest("202-A1", false, true, "Retire account");
        var resp = placementService.unbind(req, "admin1");

        assertEquals(3, resp.cancelledPreviousTasks());
        verify(taskRepository).cancelPendingAndStaleTasks(eq(30L), any(), any());
    }

    @Test
    void bindReturns409WhileAffectedWorkerIsRunning() {
        DemoDevice d = DemoDevice.builder().id(20L).udid("bxwer12wsa34").build();
        Placement p1 = Placement.builder()
                .id(10L).placementName("202-A1").classCode("202").rowLetter("A").slotNumber((short) 1).device(d).build();

        when(placementRepository.findByClassCodeAndRowLetterAndSlotNumber("202", "A", (short) 1))
                .thenReturn(Optional.of(p1));
        when(botService.isDeviceRunning("bxwer12wsa34")).thenReturn(true);

        var req = new PlacementService.BindPlacementRequest("202-A1", null, null, "mohd_shahvez", null, null);
        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> placementService.bind(req, "admin1"));
        assertEquals(409, ex.getStatusCode().value());
    }

    @Test
    void autoBindPreviewDoesNotSaveToDatabase() {
        DemoDevice existingDev = DemoDevice.builder().id(1L).udid("UDID-1").deviceName("CPH2471").build();
        Placement occupied = Placement.builder()
                .id(10L).placementName("202-A1").classCode("202").rowLetter("A").slotNumber((short) 1).device(existingDev).build();

        when(driverManager.scanOnlineAdbDevices()).thenReturn(List.of("UDID-1", "UDID-2"));
        when(placementRepository.findByClassCodeOrderByRowLetterAscSlotNumberAsc("202")).thenReturn(List.of(occupied));
        when(deviceRepository.findByUdid("UDID-1")).thenReturn(Optional.of(existingDev));
        when(placementRepository.findByDeviceId(1L)).thenReturn(Optional.of(occupied));
        when(deviceRepository.findByUdid("UDID-2")).thenReturn(Optional.empty());
        when(driverManager.detectDeviceModel("UDID-2")).thenReturn("oppoa16k");

        var resp = placementService.autoBind(new PlacementService.AutoBindRequest("202", false, null), "admin1");

        assertFalse(resp.confirmed());
        assertEquals(1, resp.alreadyBound().size());
        assertEquals("202-A1", resp.alreadyBound().getFirst().placementName());
        assertEquals(1, resp.proposals().size());
        assertEquals("UDID-2", resp.proposals().getFirst().udid());
        assertEquals("202-A2", resp.proposals().getFirst().proposedPlacement());
        verify(placementRepository, never()).save(any());
        verify(historyRepository, never()).save(any());
    }

    @Test
    void autoBindConfirmWithEditedSlotBindsDevice() {
        Placement p3 = Placement.builder()
                .id(12L).placementName("202-A3").classCode("202").rowLetter("A").slotNumber((short) 3).build();
        DemoDevice d2 = DemoDevice.builder().id(2L).udid("UDID-2").deviceName("oppoa16k").build();

        when(placementRepository.findByClassCodeAndRowLetterAndSlotNumber("202", "A", (short) 3))
                .thenReturn(Optional.of(p3));
        when(deviceRepository.findByUdid("UDID-2")).thenReturn(Optional.of(d2));
        when(accountRepository.findByPlacementId(12L)).thenReturn(Optional.empty());

        var slot = new PlacementService.AutoBindSlot("UDID-2", "oppoa16k", "202-A3", null, null);
        var resp = placementService.autoBind(new PlacementService.AutoBindRequest("202", true, List.of(slot)), "admin1");

        assertTrue(resp.confirmed());
        assertEquals(1, resp.boundResults().size());
        assertEquals("202-A3", resp.boundResults().getFirst().placementName());
        verify(historyRepository, times(1)).save(any());
    }
}
