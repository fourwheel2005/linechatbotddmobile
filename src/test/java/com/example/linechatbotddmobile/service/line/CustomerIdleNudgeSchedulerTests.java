package com.example.linechatbotddmobile.service.line;

import com.example.linechatbotddmobile.entity.UserState;
import com.example.linechatbotddmobile.repository.UserStateRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mockito;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CustomerIdleNudgeSchedulerTests {

    private static final String USER_ID = "U-idle-nudge";
    private static final ZoneId BANGKOK = ZoneId.of("Asia/Bangkok");

    private UserStateRepository repository;
    private LineMessageService messageService;
    private CustomerIdleNudgeScheduler scheduler;

    @BeforeEach
    void setUp() {
        repository = Mockito.mock(UserStateRepository.class);
        messageService = Mockito.mock(LineMessageService.class);
        scheduler = new CustomerIdleNudgeScheduler(repository, messageService, new UserConversationLockService());
        when(messageService.trySendTextMessage(anyString(), anyString())).thenReturn(true);
    }

    @Test
    void messageTextMatchesWhatTheShopAskedFor() {
        assertThat(CustomerIdleNudgeScheduler.IDLE_NUDGE_MESSAGE).isEqualTo(
                "ลูกค้าครับ😊ผมแอดมินโชค รับหน้าที่ดูแลลูกค้า ดูแลพาทำทุกขั้นตอน👉🏻จนรับยอดโอนนะครับ\n\n"
                        + "💛ทุกขั้นตอน..หากลูกค้ามีตรงไหนสงสัย ถามผมได้ตลอดเลยนะครับ🙇ถามละเอียดได้เลย ยินดีมากๆครับ");
        assertThat(CustomerIdleNudgeScheduler.IDLE_THRESHOLD_MINUTES).isEqualTo(20);
    }

    @Test
    void silentCustomerGetsTheMessageOnceAndIsMarked() {
        UserState state = customer("STEP_4_AGE", minutesAgo(21));
        givenCandidate(state);

        scheduler.sendIdleNudgeToSilentCustomers();

        verify(messageService).trySendTextMessage(USER_ID, CustomerIdleNudgeScheduler.IDLE_NUDGE_MESSAGE);
        assertThat(state.getIdleNudgeSent()).isTrue();
        verify(repository).save(state);
    }

    @Test
    void customerChattingWithTheAiOnly_noFlowState_alsoGetsIt() {
        givenCandidate(customer(null, minutesAgo(25)));

        scheduler.sendIdleNudgeToSilentCustomers();

        verify(messageService).trySendTextMessage(USER_ID, CustomerIdleNudgeScheduler.IDLE_NUDGE_MESSAGE);
    }

    @Test
    void alreadySentOnceNeverSendsAgain() {
        UserState state = customer("STEP_4_AGE", minutesAgo(30));
        state.setIdleNudgeSent(true);
        givenCandidate(state);

        scheduler.sendIdleNudgeToSilentCustomers();

        verifyNothingSent();
    }

    @ParameterizedTest
    @ValueSource(strings = {"ADMIN_MODE", "ADMIN_PHOTO_CHECK", "REJECTED"})
    void caseHeldByAdminIsSkipped(String pausedState) {
        givenCandidate(customer(pausedState, minutesAgo(30)));

        scheduler.sendIdleNudgeToSilentCustomers();

        verifyNothingSent();
    }

    @Test
    void customerWhoRepliedWhileWaitingInTheQueueIsSkipped() {
        // ตอนดึงรายชื่อยังเงียบอยู่ แต่พอถึงคิว ลูกค้าพิมพ์เข้ามาแล้ว (เช็คซ้ำภายใต้ lock)
        UserState candidate = customer("STEP_4_AGE", minutesAgo(21));
        UserState justReplied = customer("STEP_5_REPAIR", minutesAgo(0));
        when(repository.findDueIdleNudges(any(), any(), any())).thenReturn(List.of(candidate));
        when(repository.findByLineUserId(USER_ID)).thenReturn(Optional.of(justReplied));

        scheduler.sendIdleNudgeToSilentCustomers();

        verifyNothingSent();
    }

    @Test
    void notYetTwentyMinutesIsSkipped() {
        givenCandidate(customer("STEP_4_AGE", minutesAgo(19)));

        scheduler.sendIdleNudgeToSilentCustomers();

        verifyNothingSent();
    }

    @Test
    void silenceOlderThanADayIsNotNudgedAfterDowntime() {
        givenCandidate(customer("STEP_4_AGE", minutesAgo(25 * 60)));

        scheduler.sendIdleNudgeToSilentCustomers();

        verifyNothingSent();
    }

    @Test
    void failedPushIsNotMarkedSoItIsRetried() {
        when(messageService.trySendTextMessage(anyString(), anyString())).thenReturn(false);
        UserState state = customer("STEP_4_AGE", minutesAgo(21));
        givenCandidate(state);

        scheduler.sendIdleNudgeToSilentCustomers();

        assertThat(state.getIdleNudgeSent()).isFalse();
        verify(repository, never()).save(any(UserState.class));
    }

    @Test
    void firstFailedPushStopsTheRunInsteadOfHammeringEveryCustomer() {
        when(messageService.trySendTextMessage(anyString(), anyString())).thenReturn(false);
        UserState first = customer("STEP_4_AGE", minutesAgo(21));
        UserState second = customer("STEP_4_AGE", minutesAgo(22));
        second.setLineUserId("U-idle-nudge-2");
        when(repository.findDueIdleNudges(any(), any(), any())).thenReturn(List.of(first, second));
        when(repository.findByLineUserId(USER_ID)).thenReturn(Optional.of(first));
        when(repository.findByLineUserId("U-idle-nudge-2")).thenReturn(Optional.of(second));

        scheduler.sendIdleNudgeToSilentCustomers();

        verify(messageService).trySendTextMessage(USER_ID, CustomerIdleNudgeScheduler.IDLE_NUDGE_MESSAGE);
        verify(messageService, never()).trySendTextMessage(Mockito.eq("U-idle-nudge-2"), anyString());
        assertThat(first.getIdleNudgeSent()).isFalse();
        assertThat(second.getIdleNudgeSent()).isFalse();
    }

    @Test
    void queryAsksForTheTwentyMinuteWindowAndExcludesAdminStates() {
        when(repository.findDueIdleNudges(any(), any(), any())).thenReturn(List.of());
        LocalDateTime before = LocalDateTime.now(BANGKOK);

        scheduler.sendIdleNudgeToSilentCustomers();

        org.mockito.ArgumentCaptor<LocalDateTime> cutoff = org.mockito.ArgumentCaptor.forClass(LocalDateTime.class);
        org.mockito.ArgumentCaptor<LocalDateTime> oldest = org.mockito.ArgumentCaptor.forClass(LocalDateTime.class);
        verify(repository).findDueIdleNudges(cutoff.capture(), oldest.capture(),
                Mockito.eq(List.of("ADMIN_MODE", "ADMIN_PHOTO_CHECK", "REJECTED")));
        assertThat(cutoff.getValue()).isBetween(before.minusMinutes(20).minusSeconds(5), before.minusMinutes(20).plusSeconds(5));
        assertThat(oldest.getValue()).isBetween(before.minusHours(24).minusSeconds(5), before.minusHours(24).plusSeconds(5));
    }

    private void givenCandidate(UserState state) {
        when(repository.findDueIdleNudges(any(), any(), any())).thenReturn(List.of(state));
        when(repository.findByLineUserId(USER_ID)).thenReturn(Optional.of(state));
    }

    private void verifyNothingSent() {
        verify(messageService, never()).trySendTextMessage(anyString(), anyString());
        verify(repository, never()).save(any(UserState.class));
    }

    private static LocalDateTime minutesAgo(long minutes) {
        return LocalDateTime.now(BANGKOK).minusMinutes(minutes);
    }

    private static UserState customer(String currentState, LocalDateTime lastInteractionAt) {
        UserState state = new UserState();
        state.setLineUserId(USER_ID);
        state.setCurrentState(currentState);
        state.setLastInteractionAt(lastInteractionAt);
        state.setIdleNudgeSent(false);
        return state;
    }
}
