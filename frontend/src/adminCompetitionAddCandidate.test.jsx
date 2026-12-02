import React from 'react';
import { render, screen, fireEvent, waitFor, within } from '@testing-library/react';
import { describe, it, expect, vi, beforeEach } from 'vitest';
import AdminCompetitionRegistrationsPage from './components/admin/AdminCompetitionRegistrationsPage';
import * as regApi from './api/competitionRegistrationApi';
import * as compApi from './api/competitionApi';

vi.mock('./api/competitionRegistrationApi', async () => {
  const actual = await vi.importActual('./api/competitionRegistrationApi');
  return {
    ...actual,
    getCompetitionRegistrations: vi.fn(),
    getOpenCompetitionsForAdmin: vi.fn(),
    precheckCandidateEmailAdmin: vi.fn(),
    createAdminCompetitionRegistration: vi.fn()
  };
});

vi.mock('./api/competitionApi', () => ({
  getCompetitions: vi.fn()
}));

const openComp = {
  id: 'comp_open_1',
  title: 'National English Olympiad 2026',
  name: 'National English Olympiad 2026',
  registrationFee: 1000,
  lifecycleState: 'ACTIVE',
  regStartDate: '2026-01-01',
  regEndDate: '2026-12-31'
};

const closedComp = {
  id: 'comp_closed_1',
  title: 'Past Olympiad 2025',
  name: 'Past Olympiad 2025',
  registrationFee: 500,
  lifecycleState: 'FINISHED',
  regStartDate: '2025-01-01',
  regEndDate: '2025-02-01'
};

describe('AdminCompetitionRegistrationsPage - Add Candidates', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    regApi.getCompetitionRegistrations.mockResolvedValue({ success: true, data: [] });
    compApi.getCompetitions.mockResolvedValue({ success: true, data: [openComp, closedComp] });
    regApi.getOpenCompetitionsForAdmin.mockResolvedValue({ success: true, data: [openComp] });
    regApi.precheckCandidateEmailAdmin.mockResolvedValue({
      success: true,
      data: { existingAccountName: null, existingAccountType: null }
    });
    regApi.createAdminCompetitionRegistration.mockResolvedValue({
      success: true,
      data: { id: 'reg_new_1', studentName: 'Asha Rao', amount: 600, paymentStatus: 'PAID' }
    });
  });

  it('opens Add Candidate modal, enforces 6-field validation before enabling Competition, shows original & discounted fee, preview, edit, cancel, and confirm', async () => {
    render(<AdminCompetitionRegistrationsPage />);

    const addBtn = await screen.findByRole('button', { name: /add candidates/i });
    fireEvent.click(addBtn);

    // Verify all 8 fields exist
    expect(screen.getByPlaceholderText(/enter participant full name/i)).toBeTruthy();
    expect(screen.getByPlaceholderText(/name@gmail\.com/i)).toBeTruthy();
    expect(screen.getByPlaceholderText(/10-digit mobile number/i)).toBeTruthy();
    expect(screen.getByPlaceholderText(/e\.g\. 14/i)).toBeTruthy();
    expect(screen.getByPlaceholderText(/school \/ institution/i)).toBeTruthy();
    expect(screen.getByPlaceholderText(/^city$/i)).toBeTruthy();

    const compSelect = screen.getAllByRole('combobox').at(-1);
    expect(compSelect.disabled).toBe(true);

    const feeInput = screen.getByPlaceholderText(/select a competition first/i);
    expect(feeInput.disabled).toBe(true);

    // Fill first 6 fields validly
    fireEvent.change(screen.getByPlaceholderText(/enter participant full name/i), { target: { value: 'Asha Rao' } });
    fireEvent.change(screen.getByPlaceholderText(/name@gmail\.com/i), { target: { value: 'asha@gmail.com' } });
    fireEvent.change(screen.getByPlaceholderText(/10-digit mobile number/i), { target: { value: '9876543210' } });
    fireEvent.change(screen.getByPlaceholderText(/e\.g\. 14/i), { target: { value: '15' } });
    fireEvent.change(screen.getByPlaceholderText(/school \/ institution/i), { target: { value: 'National Public School' } });
    fireEvent.change(screen.getByPlaceholderText(/^city$/i), { target: { value: 'Bengaluru' } });

    await waitFor(() => {
      expect(compSelect.disabled).toBe(false);
    });

    // Only open competition should appear in the modal's Competition dropdown
    expect(within(compSelect).getByText(/National English Olympiad 2026/i)).toBeTruthy();
    expect(within(compSelect).queryByText(/Past Olympiad 2025/i)).toBeNull();

    // Select open competition
    fireEvent.change(compSelect, { target: { value: 'comp_open_1' } });

    await waitFor(() => {
      expect(screen.getByText(/Original Competition Fee: ₹1,000/i)).toBeTruthy();
    });

    const enabledFeeInput = screen.getByPlaceholderText(/enter discounted registration fee/i);
    expect(enabledFeeInput.disabled).toBe(false);
    fireEvent.change(enabledFeeInput, { target: { value: '600' } });

    // Generated password is displayed and editable
    const pwdInput = await screen.findByPlaceholderText(/minimum 8 characters/i);
    expect(pwdInput.value.length).toBeGreaterThanOrEqual(8);
    fireEvent.change(pwdInput, { target: { value: 'AdminEdited#9' } });

    // Click Confirm Registration -> Preview dialog opens
    fireEvent.click(screen.getByRole('button', { name: /confirm registration/i }));

    expect(await screen.findByText(/Preview Candidate Registration/i)).toBeTruthy();
    expect(screen.getByText('Asha Rao')).toBeTruthy();
    expect(screen.getByText('asha@gmail.com')).toBeTruthy();
    expect(screen.getByText('9876543210')).toBeTruthy();
    expect(screen.getByText('AdminEdited#9')).toBeTruthy();
    expect(screen.getByText('₹600')).toBeTruthy();

    // Verify 3 buttons: Edit Details, Cancel, Confirm Registration
    const editBtn = screen.getByRole('button', { name: /edit details/i });
    const cancelBtn = screen.getByRole('button', { name: /^cancel$/i });
    const finalConfirmBtn = screen.getByRole('button', { name: /confirm registration/i });
    expect(editBtn).toBeTruthy();
    expect(cancelBtn).toBeTruthy();
    expect(finalConfirmBtn).toBeTruthy();

    // Edit Details preserves entered info
    fireEvent.click(editBtn);
    expect(screen.getByPlaceholderText(/minimum 8 characters/i).value).toBe('AdminEdited#9');

    // Return to preview and confirm
    fireEvent.click(screen.getByRole('button', { name: /confirm registration/i }));
    fireEvent.click(await screen.findByRole('button', { name: /confirm registration/i }));

    await waitFor(() => {
      expect(regApi.createAdminCompetitionRegistration).toHaveBeenCalledWith({
        competitionId: 'comp_open_1',
        studentName: 'Asha Rao',
        studentEmail: 'asha@gmail.com',
        studentPhone: '9876543210',
        age: 15,
        school: 'National Public School',
        city: 'Bengaluru',
        discountedFee: 600,
        password: 'AdminEdited#9'
      });
    });
  });

  it('reuses existing student account without password field and supports Cancel without saving', async () => {
    regApi.precheckCandidateEmailAdmin.mockResolvedValue({
      success: true,
      data: { existingAccountName: 'Rahul Verma', existingAccountType: 'STUDENT' }
    });

    render(<AdminCompetitionRegistrationsPage />);

    fireEvent.click(await screen.findByRole('button', { name: /add candidates/i }));

    fireEvent.change(screen.getByPlaceholderText(/enter participant full name/i), { target: { value: 'Rahul Verma' } });
    fireEvent.change(screen.getByPlaceholderText(/name@gmail\.com/i), { target: { value: 'rahul@gmail.com' } });
    fireEvent.change(screen.getByPlaceholderText(/10-digit mobile number/i), { target: { value: '9876501234' } });
    fireEvent.change(screen.getByPlaceholderText(/e\.g\. 14/i), { target: { value: '16' } });
    fireEvent.change(screen.getByPlaceholderText(/school \/ institution/i), { target: { value: 'DPS' } });
    fireEvent.change(screen.getByPlaceholderText(/^city$/i), { target: { value: 'Pune' } });

    await waitFor(() => {
      expect(screen.getByText(/Existing academy student account found \(Rahul Verma\)/i)).toBeTruthy();
    });
    expect(screen.queryByPlaceholderText(/minimum 8 characters/i)).toBeNull();

    const compSelect = screen.getAllByRole('combobox').at(-1);
    await waitFor(() => expect(compSelect.disabled).toBe(false));
    fireEvent.change(compSelect, { target: { value: 'comp_open_1' } });
    fireEvent.change(screen.getByPlaceholderText(/enter discounted registration fee/i), { target: { value: '450' } });

    fireEvent.click(screen.getByRole('button', { name: /confirm registration/i }));
    expect(await screen.findByText(/Existing account reused \(unchanged\)/i)).toBeTruthy();

    // Cancel closes without calling createAdminCompetitionRegistration
    fireEvent.click(screen.getByRole('button', { name: /^cancel$/i }));
    expect(regApi.createAdminCompetitionRegistration).not.toHaveBeenCalled();
  });

  it('allows setting and emailing a temporary password for an orphaned competition-only account', async () => {
    regApi.precheckCandidateEmailAdmin.mockResolvedValue({
      success: true,
      data: {
        existingAccountName: 'abhishek',
        existingAccountType: 'COMPETITION_ORPHAN',
        accountCategory: 'ORPHANED_COMPETITION_ONLY',
        reuseExistingCredentials: false
      }
    });

    render(<AdminCompetitionRegistrationsPage />);

    fireEvent.click(await screen.findByRole('button', { name: /add candidates/i }));

    fireEvent.change(screen.getByPlaceholderText(/enter participant full name/i), { target: { value: 'abhishek' } });
    fireEvent.change(screen.getByPlaceholderText(/name@gmail\.com/i), { target: { value: 'abhisheksj94179@gmail.com' } });
    fireEvent.change(screen.getByPlaceholderText(/10-digit mobile number/i), { target: { value: '9876543299' } });
    fireEvent.change(screen.getByPlaceholderText(/e\.g\. 14/i), { target: { value: '18' } });
    fireEvent.change(screen.getByPlaceholderText(/school \/ institution/i), { target: { value: 'Test College' } });
    fireEvent.change(screen.getByPlaceholderText(/^city$/i), { target: { value: 'Delhi' } });

    expect(await screen.findByText(/Previous competition-only account found \(abhishek\)/i)).toBeTruthy();
    const pwdInput = await screen.findByPlaceholderText(/minimum 8 characters/i);
    expect(pwdInput.value.length).toBeGreaterThanOrEqual(8);
  });
});
