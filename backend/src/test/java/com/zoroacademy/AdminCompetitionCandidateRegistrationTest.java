package com.zoroacademy;

import com.zoroacademy.entity.Competition;
import com.zoroacademy.entity.CompetitionRegistration;
import com.zoroacademy.entity.User;
import com.zoroacademy.exception.BadRequestException;
import com.zoroacademy.exception.ConflictException;
import com.zoroacademy.repository.*;
import com.zoroacademy.security.AdminPasswordCryptoService;
import com.zoroacademy.service.CompetitionService;
import com.zoroacademy.service.CompetitionSetDistributionService;
import com.zoroacademy.service.EmailService;
import com.zoroacademy.service.FileStorageService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AdminCompetitionCandidateRegistrationTest {

    @Mock private CompetitionRepository competitionRepository;
    @Mock private CompetitionModuleRepository moduleRepository;
    @Mock private CompetitionRegistrationRepository registrationRepository;
    @Mock private UserRepository userRepository;
    @Mock private FileStorageService fileStorageService;
    @Mock private CompetitionSetDistributionService setDistributionService;
    @Mock private EmailService emailService;
    @Mock private PasswordEncoder passwordEncoder;
    @Mock private AdminPasswordCryptoService adminPasswordCryptoService;

    private CompetitionService competitionService;
    private User adminUser;

    @BeforeEach
    void setUp() {
        competitionService = new CompetitionService(
                competitionRepository,
                moduleRepository,
                registrationRepository,
                userRepository,
                fileStorageService
        );
        competitionService.setSetDistributionService(setDistributionService);
        competitionService.setEmailService(emailService);
        competitionService.setPasswordEncoder(passwordEncoder);
        competitionService.setAdminPasswordCryptoService(adminPasswordCryptoService);

        adminUser = new User();
        adminUser.setId("admin_1");
        adminUser.setName("Admin User");
        adminUser.setRole("ADMIN");
    }

    private Competition buildCompetition(String id, String title, LocalDate regStart, LocalDate regEnd, BigDecimal fee) {
        Competition comp = new Competition();
        comp.setId(id);
        comp.setTitle(title);
        comp.setRegStartDate(regStart != null ? regStart.toString() : null);
        comp.setRegEndDate(regEnd != null ? regEnd.toString() : null);
        comp.setRegistrationFee(fee);
        return comp;
    }

    @Test
    void getOpenCompetitionsForAdmin_filtersInclusiveOpenWindowOnly() {
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Kolkata"));
        Competition openInclusiveStart = buildCompetition("c1", "Open Today Start", today, today.plusDays(5), new BigDecimal("1000"));
        Competition openInclusiveEnd = buildCompetition("c2", "Open Today End", today.minusDays(5), today, new BigDecimal("500"));
        Competition upcoming = buildCompetition("c3", "Future Comp", today.plusDays(1), today.plusDays(10), new BigDecimal("800"));
        Competition closed = buildCompetition("c4", "Past Comp", today.minusDays(10), today.minusDays(1), new BigDecimal("800"));

        when(competitionRepository.findAll()).thenReturn(List.of(openInclusiveStart, openInclusiveEnd, upcoming, closed));

        List<Competition> open = competitionService.getOpenCompetitionsForAdmin();
        assertEquals(2, open.size());
        assertTrue(open.stream().anyMatch(c -> "c1".equals(c.getId())));
        assertTrue(open.stream().anyMatch(c -> "c2".equals(c.getId())));
    }

    @Test
    void registerCandidateByAdmin_newCandidate_createsUserHashesEditedPasswordAndRecordsDiscountedFee() {
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Kolkata"));
        Competition comp = buildCompetition("comp_1", "National English Olympiad", today.minusDays(1), today.plusDays(2), new BigDecimal("1000"));

        when(competitionRepository.findById("comp_1")).thenReturn(Optional.of(comp));
        when(registrationRepository.findByCompetitionIdAndStudentPhone("comp_1", "9876543210")).thenReturn(Optional.empty());
        when(registrationRepository.findByCompetitionIdAndStudentEmailIgnoreCase("comp_1", "asha@gmail.com")).thenReturn(Optional.empty());
        when(userRepository.findByEmailIgnoreCase("asha@gmail.com")).thenReturn(Optional.empty());
        when(passwordEncoder.encode("CustomPass!9")).thenReturn("$2a$10$hashedCustomPass");
        when(adminPasswordCryptoService.encrypt("CustomPass!9")).thenReturn("enc:CustomPass!9");
        when(userRepository.save(any(User.class))).thenAnswer(inv -> inv.getArgument(0));
        when(registrationRepository.save(any(CompetitionRegistration.class))).thenAnswer(inv -> inv.getArgument(0));

        Map<String, Object> payload = new HashMap<>();
        payload.put("competitionId", "comp_1");
        payload.put("studentName", "Asha Rao");
        payload.put("studentEmail", "asha@gmail.com");
        payload.put("studentPhone", "9876543210");
        payload.put("age", 15);
        payload.put("school", "National Public School");
        payload.put("city", "Bengaluru");
        payload.put("discountedFee", 600);
        payload.put("password", "CustomPass!9");

        CompetitionRegistration saved = competitionService.registerCandidateByAdmin(payload, adminUser);

        assertEquals("PAID", saved.getPaymentStatus());
        assertEquals(new BigDecimal("600.00"), saved.getAmount());
        assertEquals(60000L, saved.getAmountPaise());
        assertEquals("enc:CustomPass!9", saved.getEncryptedPassword());

        ArgumentCaptor<User> userCaptor = ArgumentCaptor.forClass(User.class);
        verify(userRepository).save(userCaptor.capture());
        User createdUser = userCaptor.getValue();
        assertEquals("asha@gmail.com", createdUser.getEmail());
        assertEquals("$2a$10$hashedCustomPass", createdUser.getPassword());
        assertEquals("STUDENT", createdUser.getRole());
        assertEquals("COMPETITION", createdUser.getOrigin());

        verify(setDistributionService).assignStudentToSet("comp_1", saved.getId());
        verify(emailService).sendCompetitionRegistrationSuccess(
                eq("asha@gmail.com"),
                eq("Asha Rao"),
                eq("CustomPass!9"),
                eq("National English Olympiad"),
                eq("N/A"),
                eq("₹600"),
                anyString()
        );
    }

    @Test
    void registerCandidateByAdmin_existingStudent_reusesAccountWithoutPasswordChange() {
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Kolkata"));
        Competition comp = buildCompetition("comp_1", "National English Olympiad", today.minusDays(1), today.plusDays(2), new BigDecimal("1000"));

        User existingStudent = new User();
        existingStudent.setId("usr_existing_1");
        existingStudent.setEmail("rahul@gmail.com");
        existingStudent.setName("Rahul Verma");
        existingStudent.setPassword("existing-hashed-pwd");
        existingStudent.setAdminVisiblePassword("enc:ExistingPwd");
        existingStudent.setRole("STUDENT");

        when(competitionRepository.findById("comp_1")).thenReturn(Optional.of(comp));
        when(registrationRepository.findByCompetitionIdAndStudentPhone("comp_1", "9876501234")).thenReturn(Optional.empty());
        when(registrationRepository.findByCompetitionIdAndStudentEmailIgnoreCase("comp_1", "rahul@gmail.com")).thenReturn(Optional.empty());
        when(userRepository.findByEmailIgnoreCase("rahul@gmail.com")).thenReturn(Optional.of(existingStudent));
        when(registrationRepository.save(any(CompetitionRegistration.class))).thenAnswer(inv -> inv.getArgument(0));

        Map<String, Object> payload = new HashMap<>();
        payload.put("competitionId", "comp_1");
        payload.put("studentName", "Rahul Verma");
        payload.put("studentEmail", "rahul@gmail.com");
        payload.put("studentPhone", "9876501234");
        payload.put("age", 16);
        payload.put("school", "Delhi Public School");
        payload.put("city", "Pune");
        payload.put("discountedFee", 450);

        CompetitionRegistration saved = competitionService.registerCandidateByAdmin(payload, adminUser);

        assertEquals("usr_existing_1", saved.getStudentId());
        assertEquals("PAID", saved.getPaymentStatus());
        assertEquals(new BigDecimal("450.00"), saved.getAmount());
        verify(userRepository, never()).save(any(User.class));
        assertEquals("existing-hashed-pwd", existingStudent.getPassword());

        verify(emailService).sendCompetitionRegistrationSuccess(
                eq("rahul@gmail.com"),
                eq("Rahul Verma"),
                isNull(),
                eq("National English Olympiad"),
                eq("N/A"),
                eq("₹450"),
                anyString()
        );
    }

    @Test
    void registerCandidateByAdmin_closedCompetitionOrDuplicateOrNegativeFee_throwsAndDoesNotSave() {
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Kolkata"));
        Competition closedComp = buildCompetition("comp_closed", "Closed Comp", today.minusDays(10), today.minusDays(2), new BigDecimal("1000"));
        when(competitionRepository.findById("comp_closed")).thenReturn(Optional.of(closedComp));

        Map<String, Object> payload = new HashMap<>();
        payload.put("competitionId", "comp_closed");
        payload.put("studentName", "Meera");
        payload.put("studentEmail", "meera@gmail.com");
        payload.put("studentPhone", "9876543211");
        payload.put("age", 14);
        payload.put("school", "ABC School");
        payload.put("city", "Chennai");
        payload.put("discountedFee", 500);

        assertThrows(ConflictException.class, () -> competitionService.registerCandidateByAdmin(payload, adminUser));

        payload.put("discountedFee", -10);
        assertThrows(BadRequestException.class, () -> competitionService.registerCandidateByAdmin(payload, adminUser));
        verify(registrationRepository, never()).save(any());
    }

    @Test
    void registerCandidateByAdmin_emailFailureDoesNotFailOrDuplicateRegistration() {
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Kolkata"));
        Competition comp = buildCompetition("comp_1", "Open Comp", today, today, new BigDecimal("1000"));
        when(competitionRepository.findById("comp_1")).thenReturn(Optional.of(comp));
        when(registrationRepository.findByCompetitionIdAndStudentPhone("comp_1", "9876543212")).thenReturn(Optional.empty());
        when(registrationRepository.findByCompetitionIdAndStudentEmailIgnoreCase("comp_1", "kiran@gmail.com")).thenReturn(Optional.empty());
        when(userRepository.findByEmailIgnoreCase("kiran@gmail.com")).thenReturn(Optional.empty());
        when(passwordEncoder.encode(anyString())).thenReturn("hashed");
        when(adminPasswordCryptoService.encrypt(anyString())).thenReturn("enc");
        when(userRepository.save(any(User.class))).thenAnswer(inv -> inv.getArgument(0));
        when(registrationRepository.save(any(CompetitionRegistration.class))).thenAnswer(inv -> inv.getArgument(0));
        doThrow(new RuntimeException("SMTP down")).when(emailService)
                .sendCompetitionRegistrationSuccess(any(), any(), any(), any(), any(), any(), any());

        Map<String, Object> payload = new HashMap<>();
        payload.put("competitionId", "comp_1");
        payload.put("studentName", "Kiran");
        payload.put("studentEmail", "kiran@gmail.com");
        payload.put("studentPhone", "9876543212");
        payload.put("age", 13);
        payload.put("school", "Model School");
        payload.put("city", "Kochi");
        payload.put("discountedFee", 700);

        CompetitionRegistration saved = competitionService.registerCandidateByAdmin(payload, adminUser);
        assertNotNull(saved);
        verify(registrationRepository, times(1)).save(any(CompetitionRegistration.class));
    }
}
