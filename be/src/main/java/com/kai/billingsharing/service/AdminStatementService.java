package com.kai.billingsharing.service;

import com.kai.billingsharing.dto.response.ManualSettlementResponse;
import com.kai.billingsharing.dto.response.PaymentRequestBreakdownResponse;
import com.kai.billingsharing.entity.*;
import com.kai.billingsharing.entity.enums.PaymentRequestStatus;
import com.kai.billingsharing.exception.AppException;
import com.kai.billingsharing.repository.*;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.*;

@Service
@RequiredArgsConstructor
public class AdminStatementService {
    private static final List<PaymentRequestStatus> ACTIVE =
            List.of(PaymentRequestStatus.PENDING, PaymentRequestStatus.WAITING_APPROVE);

    private final GroupRepository groups;
    private final StatementPeriodRepository periods;
    private final PaymentRequestRepository requests;
    private final ScheduledTaskService scheduledTaskService;
    private final PaymentRequestService paymentRequestService;
    private final PlatformTransactionManager transactionManager;
    private final EntityManager entityManager;
    private final AdminAuditService audit;

    public record PeriodRow(UUID id, int periodNumber, String title, LocalDateTime startDate, LocalDateTime endDate,
                            LocalDateTime processedAt, String status) {}

    public record PeriodDetail(PeriodRow period, String groupName, String snapshotJson) {}

    public record PreviewRow(String debtorName, String creditorName, long amount, long grossDebt, long nettedCredit,
                             String formula, String nettingDetailNote, int billCount, int interimPlanCount) {}

    public record Preview(String groupName, LocalDateTime asOf, int existingActiveRequests,
                          List<PreviewRow> newRequests, long totalAmount) {}

    @Transactional(readOnly = true)
    public List<PeriodRow> list(UUID groupId) {
        return periods.findByGroupIdOrderByPeriodNumberDesc(groupId).stream().map(this::row).toList();
    }

    @Transactional(readOnly = true)
    public PeriodDetail detail(UUID periodId) {
        StatementPeriod p = periods.findById(periodId)
                .orElseThrow(() -> new AppException("Kỳ sao kê không tồn tại", HttpStatus.NOT_FOUND));
        return new PeriodDetail(row(p), p.getGroup() != null ? p.getGroup().getName() : null, p.getSnapshotJson());
    }

    @Transactional
    public ManualSettlementResponse settle(UUID groupId, String reason) {
        String why = AdminAuditService.requireReason(reason);
        ManualSettlementResponse result = scheduledTaskService.settleGroupAsAdmin(groupId);
        audit.record("GROUP_SETTLE", "GROUP", groupId, why, Map.of(
                "groupName", String.valueOf(result.getGroupName()),
                "created", result.getPaymentRequestsCreated(),
                "existing", result.getPaymentRequestsExisting()));
        return result;
    }

    /**
     * Chạy thử cấn trừ rồi rollback toàn bộ. Không gửi email (outbox dùng REQUIRES_NEW nên phải chặn riêng).
     */
    public Preview preview(UUID groupId) {
        TransactionTemplate template = new TransactionTemplate(transactionManager);
        return template.execute(status -> {
            status.setRollbackOnly();
            Group group = groups.findById(groupId)
                    .orElseThrow(() -> new AppException("Nhóm không tồn tại", HttpStatus.NOT_FOUND));
            Set<UUID> before = new HashSet<>();
            requests.findByTransactionGroupIdAndStatusIn(groupId, ACTIVE).forEach(pr -> before.add(pr.getId()));
            LocalDateTime now = scheduledTaskService.businessNow();
            scheduledTaskService.withoutStatementEmails(() -> scheduledTaskService.processSummaryForGroup(group, now));
            entityManager.flush();
            List<PreviewRow> rows = new ArrayList<>();
            long total = 0;
            for (PaymentRequest pr : requests.findByTransactionGroupIdAndStatusIn(groupId, ACTIVE)) {
                if (before.contains(pr.getId())) continue;
                PaymentRequestBreakdownResponse br = paymentRequestService.parseBreakdownJson(pr.getBreakdownJson());
                Set<UUID> bills = new HashSet<>();
                pr.getSharingMembers().forEach(s -> bills.add(s.getId()));
                if (pr.getSharingMember() != null) bills.add(pr.getSharingMember().getId());
                long amount = pr.getAmount() != null ? pr.getAmount() : 0L;
                total += amount;
                rows.add(new PreviewRow(pr.getDebtor().getFullName(), pr.getCreditor().getFullName(), amount,
                        br != null && br.getGrossDebt() != null ? br.getGrossDebt() : amount,
                        br != null && br.getNettedCredit() != null ? br.getNettedCredit() : 0L,
                        br != null ? br.getFormula() : null, br != null ? br.getNettingDetailNote() : null,
                        bills.size(), br != null && br.getInterimPlans() != null ? br.getInterimPlans().size() : 0));
            }
            rows.sort(Comparator.comparing(PreviewRow::debtorName, Comparator.nullsLast(String::compareTo)));
            return new Preview(group.getName(), now, before.size(), rows, total);
        });
    }

    private PeriodRow row(StatementPeriod p) {
        return new PeriodRow(p.getId(), p.getPeriodNumber() != null ? p.getPeriodNumber() : 0,
                ScheduledTaskService.formatPeriodTitle(p.getStartDate(), p.getEndDate()),
                p.getStartDate(), p.getEndDate(), p.getProcessedAt(), p.getStatus());
    }
}
