package com.zoroacademy;

import com.zoroacademy.entity.Competition;
import com.zoroacademy.entity.CompetitionRegistration;
import com.zoroacademy.entity.Enrollment;
import com.zoroacademy.entity.User;
import com.zoroacademy.exception.BadRequestException;
import com.zoroacademy.exception.ConflictException;
import com.zoroacademy.repository.*;
import com.zoroacademy.security.AdminPasswordCryptoService;
import com.zoroacademy.service.AdminDashboardService;
import com.zoroacademy.service.CompetitionService;
import com.zoroacademy.service.CompetitionSetDistributionService;
import com.zoroacademy.service.EmailService;
import com.zoroacademy.service.FileStorageService;
import com.zoroacademy.service.RefreshTokenService;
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
    @Mock private EnrollmentRepository enrollmentRepository;
    @Mock private StudentCourseBatchRepository studentCourseBatchRepository;
    @Mock private RefreshTokenService refreshTokenService;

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
        competitionService.setEnrollmentRepository(enrollmentRepository);
        competitionService.setStudentCourseBatchRepository(studentCourseBatchRepository);
        competitionService.setRefreshTokenService(refreshTokenService);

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

    @Test
    void deleteCompetition_revokesOrphanedCompetitionOnlyUserAndPreservesAcademyAndMultiCompUsers() {
        Competition comp1 = buildCompetition("comp_1", "Comp 1", LocalDate.now(), LocalDate.now().plusDays(5), new BigDecimal("500"));
        Competition comp2 = buildCompetition("comp_2", "Comp 2", LocalDate.now(), LocalDate.now().plusDays(5), new BigDecimal("500"));

        User compOnlyUser = new User();
        compOnlyUser.setId("usr_comp_only");
        compOnlyUser.setEmail("abhisheksj94179@gmail.com");
        compOnlyUser.setRole("STUDENT");
        compOnlyUser.setOrigin("COMPETITION");
        compOnlyUser.setStatus("Active");

        User academyUser = new User();
        academyUser.setId("usr_academy");
        academyUser.setEmail("academy@gmail.com");
        academyUser.setRole("STUDENT");
        academyUser.setOrigin("LEARNING");
        academyUser.setStatus("Active");

        User multiCompUser = new User();
        multiCompUser.setId("usr_multi");
        multiCompUser.setEmail("multi@gmail.com");
        multiCompUser.setRole("STUDENT");
        multiCompUser.setOrigin("COMPETITION");
        multiCompUser.setStatus("Active");

        CompetitionRegistration r1 = new CompetitionRegistration();
        r1.setId("reg_1");
        r1.setCompetition(comp1);
        r1.setStudentId("usr_comp_only");
        r1.setStudentEmail("abhisheksj94179@gmail.com");
        r1.setPaymentStatus("PAID");

        CompetitionRegistration r2 = new CompetitionRegistration();
        r2.setId("reg_2");
        r2.setCompetition(comp1);
        r2.setStudentId("usr_academy");
        r2.setStudentEmail("academy@gmail.com");
        r2.setPaymentStatus("PAID");

        CompetitionRegistration r3 = new CompetitionRegistration();
        r3.setId("reg_3");
        r3.setCompetition(comp1);
        r3.setStudentId("usr_multi");
        r3.setStudentEmail("multi@gmail.com");
        r3.setPaymentStatus("PAID");

        CompetitionRegistration r3Other = new CompetitionRegistration();
        r3Other.setId("reg_3_other");
        r3Other.setCompetition(comp2);
        r3Other.setStudentId("usr_multi");
        r3Other.setStudentEmail("multi@gmail.com");
        r3Other.setPaymentStatus("PAID");

        when(competitionRepository.findById("comp_1")).thenReturn(Optional.of(comp1));
        when(registrationRepository.findByCompetitionId("comp_1")).thenReturn(List.of(r1, r2, r3));
        when(userRepository.findById("usr_comp_only")).thenReturn(Optional.of(compOnlyUser));
        when(userRepository.findById("usr_academy")).thenReturn(Optional.of(academyUser));
        when(userRepository.findById("usr_multi")).thenReturn(Optional.of(multiCompUser));
        when(userRepository.findByEmailIgnoreCase("abhisheksj94179@gmail.com")).thenReturn(Optional.of(compOnlyUser));
        when(userRepository.findByEmailIgnoreCase("academy@gmail.com")).thenReturn(Optional.of(academyUser));
        when(userRepository.findByEmailIgnoreCase("multi@gmail.com")).thenReturn(Optional.of(multiCompUser));

        when(registrationRepository.findByStudentId("usr_comp_only")).thenReturn(Collections.emptyList());
        when(registrationRepository.findByStudentEmailIgnoreCase("abhisheksj94179@gmail.com")).thenReturn(Collections.emptyList());
        when(registrationRepository.findByStudentId("usr_multi")).thenReturn(List.of(r3Other));
        when(registrationRepository.findByStudentEmailIgnoreCase("multi@gmail.com")).thenReturn(List.of(r3Other));

        competitionService.deleteCompetition("comp_1");

        verify(registrationRepository).deleteAll(argThat(list -> {
            int count = 0;
            for (CompetitionRegistration ignored : list) count++;
            return count == 3;
        }));
        verify(competitionRepository).deleteById("comp_1");
        assertEquals("Inactive", compOnlyUser.getStatus());
        verify(refreshTokenService).revokeAllForUser("usr_comp_only");
        assertEquals("Active", academyUser.getStatus());
        assertEquals("Active", multiCompUser.getStatus());
        verify(refreshTokenService, never()).revokeAllForUser("usr_academy");
        verify(refreshTokenService, never()).revokeAllForUser("usr_multi");
    }

    @Test
    void precheckAndRegister_orphanedCompetitionOnlyAccount_issuesTempPasswordAndEmailsIt() {
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Kolkata"));
        Competition comp = buildCompetition("comp_2", "Olympiad 2026", today.minusDays(1), today.plusDays(2), new BigDecimal("1000"));

        User orphanUser = new User();
        orphanUser.setId("usr_orphan");
        orphanUser.setName("abhishek");
        orphanUser.setEmail("abhisheksj94179@gmail.com");
        orphanUser.setRole("STUDENT");
        orphanUser.setOrigin("COMPETITION");
        orphanUser.setStatus("Inactive");
        orphanUser.setPassword("old-hash");

        when(userRepository.findByEmailIgnoreCase("abhisheksj94179@gmail.com")).thenReturn(Optional.of(orphanUser));
        when(enrollmentRepository.findByStudentId("usr_orphan")).thenReturn(Collections.emptyList());
        when(studentCourseBatchRepository.findByStudentId("usr_orphan")).thenReturn(Collections.emptyList());
        when(registrationRepository.findByStudentId("usr_orphan")).thenReturn(Collections.emptyList());
        when(registrationRepository.findByStudentEmailIgnoreCase("abhisheksj94179@gmail.com")).thenReturn(Collections.emptyList());

        Map<String, Object> precheck = competitionService.precheckRegistrationEmail(null, "abhisheksj94179@gmail.com");
        assertEquals("ORPHANED_COMPETITION_ONLY", precheck.get("accountCategory"));
        assertEquals(false, precheck.get("reuseExistingCredentials"));

        when(competitionRepository.findById("comp_2")).thenReturn(Optional.of(comp));
        when(registrationRepository.findByCompetitionIdAndStudentPhone("comp_2", "9876543299")).thenReturn(Optional.empty());
        when(registrationRepository.findByCompetitionIdAndStudentEmailIgnoreCase("comp_2", "abhisheksj94179@gmail.com")).thenReturn(Optional.empty());
        when(passwordEncoder.encode("TempPass!2026")).thenReturn("$2a$10$tempHash");
        when(adminPasswordCryptoService.encrypt("TempPass!2026")).thenReturn("enc:TempPass!2026");
        when(userRepository.save(any(User.class))).thenAnswer(inv -> inv.getArgument(0));
        when(registrationRepository.save(any(CompetitionRegistration.class))).thenAnswer(inv -> inv.getArgument(0));

        Map<String, Object> payload = new HashMap<>();
        payload.put("competitionId", "comp_2");
        payload.put("studentName", "abhishek");
        payload.put("studentEmail", "abhisheksj94179@gmail.com");
        payload.put("studentPhone", "9876543299");
        payload.put("age", 18);
        payload.put("school", "Test College");
        payload.put("city", "Delhi");
        payload.put("discountedFee", 500);
        payload.put("password", "TempPass!2026");

        CompetitionRegistration saved = competitionService.registerCandidateByAdmin(payload, adminUser);

        assertEquals("usr_orphan", saved.getStudentId());
        assertEquals("Active", orphanUser.getStatus());
        assertTrue(orphanUser.getMustChangePassword());
        assertEquals("$2a$10$tempHash", orphanUser.getPassword());
        verify(emailService).sendCompetitionRegistrationSuccess(
                eq("abhisheksj94179@gmail.com"),
                eq("abhishek"),
                eq("TempPass!2026"),
                eq("Olympiad 2026"),
                eq("N/A"),
                eq("₹500"),
                anyString()
        );
    }

    @Test
    void adminDashboardService_totalStudentsUsesGenuineAcademyStudentsOnly() {
        CourseRepository courseRepo = mock(CourseRepository.class);
        BatchRepository batchRepo = mock(BatchRepository.class);
        StudentFeeRepository feeRepo = mock(StudentFeeRepository.class);
        FeePaymentRepository paymentRepo = mock(FeePaymentRepository.class);
        ExpenseRepository expenseRepo = mock(ExpenseRepository.class);
        SalaryRecordRepository salaryRepo = mock(SalaryRecordRepository.class);
        AttendanceRecordRepository attRepo = mock(AttendanceRecordRepository.class);
        ActivityLogRepository actRepo = mock(ActivityLogRepository.class);

        when(userRepository.countLearningStudents()).thenReturn(7L);
        when(feeRepo.sumTotalPaidAmount()).thenReturn(BigDecimal.ZERO);
        when(feeRepo.sumTotalDueAmount()).thenReturn(BigDecimal.ZERO);
        when(registrationRepository.sumPaidCompetitionFees()).thenReturn(BigDecimal.ZERO);
        when(expenseRepo.sumTotalAmount()).thenReturn(BigDecimal.ZERO);
        when(salaryRepo.sumPaidSalaries()).thenReturn(BigDecimal.ZERO);

        AdminDashboardService dashboardService = new AdminDashboardService(
                userRepository, courseRepo, batchRepo, feeRepo, paymentRepo,
                expenseRepo, salaryRepo, registrationRepository, attRepo, actRepo
        );

        Map<String, Object> data = dashboardService.getDashboardData();
        assertEquals(7L, data.get("studentCount"));
        assertEquals(7L, data.get("totalStudents"));
        verify(userRepository, never()).countByRoleIgnoreCase("STUDENT");
    }
}
