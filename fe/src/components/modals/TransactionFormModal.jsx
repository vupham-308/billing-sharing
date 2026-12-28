import React, { useState, useEffect, useLayoutEffect, useRef, useId } from "react";
import { X, Receipt, Check, AlertCircle } from "lucide-react";
import { formatVND, formatNumber } from "../../utils/formatters";
import { splitAmount } from "../../utils/splitAmount";
import { sanitizeAmountInput, evaluateAmountExpression } from "../../utils/amountExpression";
import { groupApi } from "../../services/api";

export function TransactionModalFrame({ title, onClose, busy, children }) {
  const headingId = useId();
  useEffect(() => {
    const handleKeyDown = (event) => {
      if (event.key === "Escape" && !busy) onClose();
    };
    window.addEventListener("keydown", handleKeyDown);
    return () => window.removeEventListener("keydown", handleKeyDown);
  }, [busy, onClose]);

  return (
    <div
      className="fixed inset-0 z-50 flex items-end sm:items-center justify-center p-0 sm:p-4 bg-slate-900/50 backdrop-blur-xs overflow-y-auto"
      onClick={(e) => { if (e.target === e.currentTarget && !busy) onClose(); }}
    >
      <div role="dialog" aria-modal="true" aria-labelledby={headingId}
        className="relative w-full max-w-xl bg-white rounded-t-2xl sm:rounded-2xl shadow-xl border border-slate-200 overflow-hidden sm:my-6 max-h-[92dvh] flex flex-col">
        <div className="flex items-center justify-between px-4 sm:px-6 py-3.5 sm:py-4 border-b border-slate-100 bg-slate-50/50 shrink-0">
          <div className="flex items-center gap-2">
            <div className="w-8 h-8 rounded-lg bg-indigo-50 text-indigo-600 flex items-center justify-center">
              <Receipt className="w-4 h-4" aria-hidden="true" />
            </div>
            <h3 id={headingId} className="font-bold text-slate-900 text-base">{title}</h3>
          </div>
          <button type="button" aria-label="Đóng" onClick={onClose} disabled={busy}
            className="p-1.5 rounded-lg text-slate-400 hover:text-slate-600 hover:bg-slate-100 disabled:opacity-50">
            <X className="w-5 h-5" aria-hidden="true" />
          </button>
        </div>
        {children}
      </div>
    </div>
  );
}

export default function TransactionFormModal({
  isOpen,
  onClose,
  groups = [],
  onSubmit,
  currentUserId,
  defaultGroupId,
  editDraft,
}) {
  const isEditing = Boolean(editDraft);
  const [groupId, setGroupId] = useState(editDraft?.groupId || "");
  const [title, setTitle] = useState(editDraft?.title || "");
  const [totalAmount, setTotalAmount] = useState(() => isEditing ? String(editDraft.totalAmount) : "");
  const [isAmountFocused, setIsAmountFocused] = useState(false);
  const [splitType, setSplitType] = useState(isEditing ? "CUSTOM" : "EQUAL");
  const [members, setMembers] = useState(editDraft?.sharingMembers || []);
  const [loadingMembers, setLoadingMembers] = useState(false);
  const [selectedMemberIds, setSelectedMemberIds] = useState(() =>
    editDraft?.sharingMembers.filter((member) => member.shareId).map((member) => member.userId) || []);
  const [customShares, setCustomShares] = useState(() => isEditing
    ? Object.fromEntries(editDraft.sharingMembers.map((member) => [member.userId, member.shareAmount]))
    : null);
  const [paidByMember, setPaidByMember] = useState({});
  const [shareDraft, setShareDraft] = useState(null);
  const [error, setError] = useState("");
  const [isSubmitting, setIsSubmitting] = useState(false);

  const amountInputRef = useRef(null);
  const shareInputToSelect = useRef(null);
  const prevIsOpenRef = useRef(false);

  useLayoutEffect(() => {
    if (isAmountFocused) amountInputRef.current?.select();
  }, [isAmountFocused]);

  useLayoutEffect(() => {
    shareInputToSelect.current?.select();
    shareInputToSelect.current = null;
  }, [shareDraft?.memberId]);

  const resetForm = () => {
    setTitle("");
    setTotalAmount("");
    setIsAmountFocused(false);
    setSplitType("EQUAL");
    setCustomShares(null);
    setShareDraft(null);
    setError("");
    setIsSubmitting(false);
  };

  const handleClose = () => {
    if (!isEditing) resetForm();
    onClose();
  };

  useEffect(() => {
    if (isEditing) return;
    if (isOpen && !prevIsOpenRef.current) {
      resetForm();
      const chosenGroupId = (defaultGroupId && groups.some((g) => g.id === defaultGroupId))
        ? defaultGroupId
        : (groupId && groups.some((g) => g.id === groupId))
          ? groupId
          : (groups[0]?.id || "");
      setGroupId(chosenGroupId);
    } else if (isOpen && groups.length > 0 && (!groupId || !groups.some((g) => g.id === groupId))) {
      setGroupId(groups[0].id);
    }
    prevIsOpenRef.current = isOpen;
  }, [isEditing, isOpen, defaultGroupId, groups, groupId]);

  useEffect(() => {
    if (!isOpen || !groupId || isEditing) return;
    let isCancelled = false;

    async function fetchMembers() {
      const selectedGroup = groups.find((g) => g.id === groupId);
      let groupMembers = selectedGroup?.members || [];
      if (!groupMembers || groupMembers.length === 0) {
        setLoadingMembers(true);
        try {
          groupMembers = await groupApi.getMembers(groupId);
        } catch (err) {
          console.error("Không thể tải thành viên của nhóm", err);
          groupMembers = [];
        } finally {
          if (!isCancelled) setLoadingMembers(false);
        }
      }

      if (!isCancelled) {
        setMembers(groupMembers);
        const allIds = groupMembers.map((m) => m.userId || m.id);
        setSelectedMemberIds(allIds);

        setCustomShares(null);
        setShareDraft(null);
      }
    }

    fetchMembers();
    return () => {
      isCancelled = true;
    };
  }, [isOpen, groupId, groups, isEditing]);

  const handleAmountChange = (e) => {
    const rawVal = sanitizeAmountInput(e.target.value);

    if (rawVal && !/[+\-*/()]/.test(rawVal) && !Number.isSafeInteger(Number(rawVal))) {
      setError("Số tiền quá lớn để chia chính xác.");
      return;
    }

    setTotalAmount(rawVal);
    if (!isEditing) setCustomShares(null);
    setShareDraft(null);
    setError("");
  };

  if (!isOpen) return null;

  const toggleMember = (id) => {
    const wasSelected = selectedMemberIds.includes(id);
    if (wasSelected && selectedMemberIds.length <= 1) return;
    if (isEditing && splitType === "CUSTOM") {
      setCustomShares({ ...commitShareDraft(), [id]: 0 });
    } else {
      setCustomShares(null);
    }
    setShareDraft(null);
    setSelectedMemberIds(wasSelected
      ? selectedMemberIds.filter((memberId) => memberId !== id)
      : [...selectedMemberIds, id]);
  };

  const handleCustomShareChange = (memberId, value) => {
    setSplitType("CUSTOM");
    let rawVal = value.replace(/\D/g, "");
    if (rawVal.length > 1 && rawVal.startsWith("0")) {
      rawVal = rawVal.replace(/^0+/, "") || "0";
    }
    setShareDraft({ memberId, value: rawVal });
    setError("");
  };

  // Calculations
  const amountEval = evaluateAmountExpression(totalAmount);
  const hasValidTotal = amountEval.valid && (isEditing ? amountEval.value >= 0 : amountEval.value > 0);
  const numericTotal = amountEval.valid && amountEval.value > 0 ? amountEval.value : 0;
  const showExpressionPreview = amountEval.hasOperator && amountEval.valid;
  const displayedAmountValue = isAmountFocused
    ? totalAmount
    : totalAmount === ""
    ? ""
    : amountEval.valid && !amountEval.hasOperator
    ? formatNumber(totalAmount)
    : totalAmount;

  const equalShares = splitAmount(numericTotal, selectedMemberIds, currentUserId);
  const baseShares = customShares || equalShares;
  const currentShares = shareDraft
    ? { ...baseShares, [shareDraft.memberId]: shareDraft.value === "" ? 0 : Number(shareDraft.value) }
    : baseShares;
  const displayedShares = currentShares;

  const customSum = selectedMemberIds.reduce((sum, id) => sum + (displayedShares[id] || 0), 0);
  const diff = customSum - numericTotal;
  const isCustomBalanced = hasValidTotal && diff === 0;
  const invalidShare = (id, shares) => {
    const amount = shares[id] ?? 0;
    const hasSavedShare = isEditing && members.some((member) => member.userId === id && member.shareId);
    return !Number.isSafeInteger(amount) || amount < (hasSavedShare ? 0 : 1);
  };
  const hasInvalidShare = selectedMemberIds.some((id) => invalidShare(id, displayedShares));

  const commitAmountExpression = () => {
    if (!totalAmount) return true;
    if (!amountEval.hasOperator) {
      if (!amountEval.valid && amountEval.error) {
        setError(amountEval.error);
        return false;
      }
      return true;
    }
    if (!amountEval.valid) {
      setError(amountEval.error || "Biểu thức số tiền không hợp lệ");
      return false;
    }
    if (amountEval.value < 0 || (!isEditing && amountEval.value === 0)) {
      setTotalAmount("0");
      setError(isEditing ? "Vui lòng nhập tổng số tiền hợp lệ" : "Vui lòng nhập tổng số tiền hợp lệ (> 0)");
      return false;
    }
    setTotalAmount(String(amountEval.value));
    setError("");
    return true;
  };

  const commitShareDraft = (memberId = shareDraft?.memberId) => {
    if (!shareDraft || (memberId && shareDraft.memberId !== memberId)) {
      return customShares || equalShares;
    }
    if (shareDraft.value === "") {
      setShareDraft(null);
      setError("");
      return customShares || equalShares;
    }
    const nextVal = Number(shareDraft.value);
    const base = customShares || equalShares;
    const next = { ...base, [shareDraft.memberId]: nextVal };
    setCustomShares(next);
    setShareDraft(null);
    setError("");
    return next;
  };

  const handleSubmit = async (e) => {
    e.preventDefault();
    setError("");
    if (!commitAmountExpression()) {
      return;
    }
    const committedShares = commitShareDraft();

    if (!groupId) {
      setError("Vui lòng chọn nhóm chi tiêu");
      return;
    }
    if (!title.trim()) {
      setError("Vui lòng nhập tên hóa đơn/khoản chi");
      return;
    }
    if (!hasValidTotal) {
      setError(isEditing ? "Vui lòng nhập tổng số tiền hợp lệ" : "Vui lòng nhập tổng số tiền hợp lệ (> 0)");
      return;
    }
    if (selectedMemberIds.length === 0) {
      setError("Phải có ít nhất 1 người tham gia chia tiền");
      return;
    }

    const committedSum = selectedMemberIds.reduce((sum, id) => sum + (committedShares[id] || 0), 0);
    const hasInvalidCommitted = selectedMemberIds.some((id) => invalidShare(id, committedShares));
    if (committedSum !== numericTotal || hasInvalidCommitted) {
      setError(isEditing
        ? "Tổng tiền chia phải bằng tổng hóa đơn và phần chia mới phải từ 1 đồng."
        : "Tổng tiền chia phải bằng tổng hóa đơn và mỗi người phải có ít nhất 1 đồng.");
      return;
    }
    const shares = selectedMemberIds.map((id) => ({ userId: id, shareAmount: committedShares[id] ?? 0 }));

    setIsSubmitting(true);
    try {
      if (isEditing) {
        const selectedShares = new Map(shares.map(({ userId, shareAmount }) => [userId, shareAmount]));
        const sharingMembers = members.filter(({ userId, shareId }) => shareId || selectedShares.has(userId))
          .map((member) => ({
            ...(member.shareId ? { id: member.shareId } : { userId: member.userId }),
            shareAmount: selectedShares.get(member.userId) ?? 0,
            isPaid: member.userId === currentUserId || (paidByMember[member.userId] ?? Boolean(member.isPaid)),
          }));
        await onSubmit({ title: title.trim(), totalAmount: numericTotal, sharingMembers });
      } else {
        await onSubmit({ groupId, title: title.trim(), totalAmount: numericTotal, shares });
        resetForm();
        onClose();
      }
    } catch (err) {
      setError(err.response?.data?.message || err.message || (isEditing ? "Không thể lưu hóa đơn." : "Không thể tạo hóa đơn mới."));
    } finally {
      setIsSubmitting(false);
    }
  };

  return (
    <TransactionModalFrame title={isEditing ? "Sửa hóa đơn của bạn" : "Thêm hóa đơn / Chi tiêu mới"}
      onClose={handleClose} busy={isEditing && isSubmitting}>
        <form onSubmit={handleSubmit} className="p-4 sm:p-6 space-y-4 overflow-y-auto flex-1 pb-[calc(1rem+env(safe-area-inset-bottom))] sm:pb-6">
          {error && (
            <div role="alert" className="flex items-center gap-2 p-3 text-xs text-rose-700 bg-rose-50 border border-rose-200 rounded-xl">
              <AlertCircle className="w-4 h-4 shrink-0 text-rose-500" />
              <span>{error}</span>
            </div>
          )}

          {/* Nhóm */}
          <div>
            <label className="block text-xs font-semibold text-slate-700 uppercase tracking-wider mb-1.5">
              Nhóm chi tiêu
            </label>
            <select
              aria-label="Nhóm chi tiêu"
              disabled={isEditing}
              value={groupId}
              onChange={(e) => setGroupId(e.target.value)}
              className="w-full px-3.5 py-2.5 bg-slate-50 border border-slate-200 rounded-xl text-sm focus:outline-none focus:ring-2 focus:ring-indigo-500/20 focus:border-indigo-500"
            >
              {groups.map((g) => (
                <option key={g.id} value={g.id}>
                  {g.name}
                </option>
              ))}
              {isEditing && !groups.some((group) => group.id === groupId) && <option value={groupId}>Nhóm hiện tại</option>}
            </select>
          </div>

          {/* Tiêu đề & Tổng tiền */}
          <div className="grid grid-cols-1 sm:grid-cols-2 gap-4">
            <div>
              <label className="block text-xs font-semibold text-slate-700 uppercase tracking-wider mb-1.5">
                Tên khoản chi
              </label>
              <input
                type="text"
                aria-label="Tên khoản chi"
                maxLength={isEditing ? 255 : undefined}
                placeholder="VD: Tiền phòng tháng 9, Ăn lẩu..."
                value={title}
                onChange={(e) => setTitle(e.target.value)}
                className="w-full px-3.5 py-2.5 bg-slate-50 border border-slate-200 rounded-xl text-sm focus:outline-none focus:ring-2 focus:ring-indigo-500/20 focus:border-indigo-500"
              />
            </div>
            <div>
              <div className="flex items-center justify-between mb-1.5">
                <label className="block text-xs font-semibold text-slate-700 uppercase tracking-wider">
                  Tổng số tiền (VNĐ)
                </label>
                {numericTotal > 0 && isAmountFocused && !amountEval.hasOperator && (
                  <span className="text-xs font-medium text-slate-400">
                    = {formatVND(numericTotal)}
                  </span>
                )}
              </div>
              <div className="flex items-center w-full px-3.5 py-2.5 bg-slate-50 border border-slate-200 rounded-xl focus-within:ring-2 focus-within:ring-indigo-500/20 focus-within:border-indigo-500">
                <input
                  ref={amountInputRef}
                  type="text"
                  placeholder="0"
                  aria-label="Tổng số tiền"
                  inputMode="text"
                  value={displayedAmountValue}
                  onFocus={() => setIsAmountFocused(true)}
                  onBlur={() => {
                    setIsAmountFocused(false);
                    commitAmountExpression();
                  }}
                  onChange={handleAmountChange}
                  onKeyDown={(e) => {
                    if (e.key === "Enter") {
                      e.preventDefault();
                      commitAmountExpression();
                      setIsAmountFocused(false);
                      e.target.blur();
                    }
                  }}
                  className="flex-1 min-w-0 bg-transparent text-sm font-bold text-slate-900 focus:outline-none"
                />
                {showExpressionPreview && (
                  <span
                    data-testid="amount-expression-preview"
                    className="ml-2 shrink-0 text-xs font-medium text-slate-400 select-none"
                  >
                    ={formatNumber(amountEval.value)}
                  </span>
                )}
              </div>
            </div>
          </div>

          {/* Cách chia tiền */}
          <div>
            <label className="block text-xs font-semibold text-slate-700 uppercase tracking-wider mb-1.5">
              Phương thức chia tiền
            </label>
            <div className="grid grid-cols-2 gap-3">
              <button
                type="button"
                aria-pressed={splitType === "EQUAL"}
                onClick={() => { setSplitType("EQUAL"); setCustomShares(null); setShareDraft(null); setError(""); }}
                className={`py-2 px-3 rounded-xl border text-xs font-semibold transition-all ${
                  splitType === "EQUAL"
                    ? "border-indigo-600 bg-indigo-50/50 text-indigo-700 shadow-2xs"
                    : "border-slate-200 bg-white text-slate-600 hover:bg-slate-50"
                }`}
              >
                Chia đều (ưu tiên phần lẻ cho người trả)
              </button>
              <button
                type="button"
                aria-pressed={splitType === "CUSTOM"}
                onClick={() => {
                  setSplitType("CUSTOM");
                  if (!customShares) {
                    setCustomShares({ ...equalShares });
                  }
                }}
                className={`py-2 px-3 rounded-xl border text-xs font-semibold transition-all ${
                  splitType === "CUSTOM"
                    ? "border-indigo-600 bg-indigo-50/50 text-indigo-700 shadow-2xs"
                    : "border-slate-200 bg-white text-slate-600 hover:bg-slate-50"
                }`}
              >
                Tùy chỉnh số tiền từng người
              </button>
            </div>
            <p className="mt-2 text-xs text-slate-500">
              Nhập số tiền cho từng người. Tổng số tiền chia phải bằng chính xác tổng hóa đơn để có thể {isEditing ? "lưu" : "tạo"}.
            </p>
          </div>

          {/* Danh sách người tham gia chia */}
          <div>
            <div className="flex flex-wrap items-center justify-between gap-1 mb-2">
              <label className="block text-xs font-semibold text-slate-700 uppercase tracking-wider">
                Thành viên chia ({selectedMemberIds.length}/{members.length})
              </label>
              <div className="flex items-center gap-1.5">
                <span
                  aria-label="Tổng đã chia / tổng hóa đơn"
                  className={`text-xs font-semibold ${
                    numericTotal > 0 && isCustomBalanced
                      ? "text-emerald-600"
                      : diff < 0
                      ? "text-amber-600"
                      : "text-rose-600"
                  }`}
                >
                  {formatVND(customSum)} / {formatVND(numericTotal)}
                </span>
                {numericTotal > 0 && (
                  <span
                    className={`text-[11px] font-medium ${
                      isCustomBalanced
                        ? "text-emerald-600"
                        : diff < 0
                        ? "text-amber-600"
                        : "text-rose-600"
                    }`}
                  >
                    {isCustomBalanced
                      ? "(Đã khớp)"
                      : diff < 0
                      ? `(Thiếu ${formatVND(Math.abs(diff))})`
                      : `(Dư ${formatVND(diff)})`}
                  </span>
                )}
              </div>
            </div>

            <div className="space-y-2 max-h-52 overflow-y-auto pr-1">
              {members.map((member) => {
                const memberId = member.userId || member.id;
                const isSelected = selectedMemberIds.includes(memberId);
                const isMe = memberId === currentUserId;
                const memberName = member.fullName || member.name || (isMe ? "Bạn" : "Thành viên");
                const isPaid = isMe || (paidByMember[memberId] ?? Boolean(member.isPaid));

                return (
                  <div
                    key={memberId}
                    className={`flex items-center justify-between p-2.5 rounded-xl border transition-all ${
                      isSelected
                        ? "bg-slate-50/80 border-slate-200"
                        : "bg-white border-slate-100 opacity-60"
                    }`}
                  >
                    <div className="flex flex-1 min-w-0 flex-wrap items-center gap-x-2 gap-y-1 pr-2">
                      <button
                        type="button"
                        aria-pressed={isSelected}
                        onClick={() => toggleMember(memberId)}
                        className="flex items-center gap-2.5 cursor-pointer select-none min-w-0 text-left"
                      >
                        <span
                          className={`w-5 h-5 rounded-md flex items-center justify-center border transition-colors shrink-0 ${
                            isSelected
                              ? "bg-indigo-600 border-indigo-600 text-white"
                              : "border-slate-300 bg-white"
                          }`}
                        >
                          {isSelected && <Check className="w-3.5 h-3.5 stroke-[3]" aria-hidden="true" />}
                        </span>
                        <span className="text-xs font-medium text-slate-800 truncate">
                          {memberName} {isMe && "(Bạn)"}
                        </span>
                      </button>
                      {isEditing && (isSelected || member.shareId) && (
                        <label className="flex items-center gap-1 whitespace-nowrap text-[11px] text-slate-500">
                          <input type="checkbox" aria-label={`Đã trả: ${memberName}`} checked={isPaid} disabled={isMe}
                            onChange={(e) => setPaidByMember({ ...paidByMember, [memberId]: e.target.checked })}
                            className="size-3.5 accent-indigo-600" />
                          Đã trả
                        </label>
                      )}
                    </div>

                    {isSelected && (
                      <div className="flex items-center gap-1.5 w-28 sm:w-36 shrink-0">
                        <input
                          type="text"
                          aria-label={`Số tiền của ${memberName}`}
                          inputMode="numeric"
                          value={
                            shareDraft?.memberId === memberId
                              ? shareDraft.value
                              : displayedShares[memberId] !== undefined && displayedShares[memberId] !== null
                              ? formatNumber(displayedShares[memberId])
                              : ""
                          }
                          disabled={isEditing ? !hasValidTotal : numericTotal < selectedMemberIds.length}
                          onFocus={(e) => {
                            shareInputToSelect.current = e.currentTarget;
                            setShareDraft({
                              memberId,
                              value: displayedShares[memberId] !== undefined && displayedShares[memberId] !== null ? String(displayedShares[memberId]) : ""
                            });
                          }}
                          onChange={(e) => handleCustomShareChange(memberId, e.target.value)}
                          onBlur={() => commitShareDraft(memberId)}
                          onKeyDown={(e) => {
                            if (e.key === "Enter") {
                              e.preventDefault();
                              commitShareDraft(memberId);
                            }
                          }}
                          placeholder="0"
                          className="w-full px-2 py-1 bg-white border border-slate-200 rounded-lg text-xs font-bold text-right text-slate-800 focus:outline-none focus:border-indigo-500"
                        />
                        <span className="text-[11px] text-slate-400 font-medium">đ</span>
                      </div>
                    )}
                  </div>
                );
              })}

              {loadingMembers ? (
                <div className="py-4 text-center text-xs text-slate-400">
                  Đang tải thành viên nhóm...
                </div>
              ) : members.length === 0 ? (
                <div className="py-4 text-center text-xs text-slate-400">
                  Chưa tải được thành viên của nhóm. Vui lòng thử lại.
                </div>
              ) : null}
            </div>
          </div>

          <div className="pt-3 border-t border-slate-100 flex items-center justify-end gap-3">
            <button
              type="button"
              onClick={handleClose}
              disabled={isEditing && isSubmitting}
              className="px-4 py-2 text-sm font-semibold text-slate-700 hover:bg-slate-100 rounded-xl transition-colors disabled:opacity-50"
            >
              Hủy
            </button>
            <button
              type="submit"
              disabled={isSubmitting || !isCustomBalanced || hasInvalidShare || selectedMemberIds.length === 0}
              className="px-5 py-2 text-sm font-semibold bg-indigo-600 hover:bg-indigo-700 text-white rounded-xl shadow-xs transition-all disabled:opacity-50 disabled:cursor-not-allowed"
            >
              {isEditing
                ? (isSubmitting ? "Đang lưu..." : "Lưu thay đổi")
                : (isSubmitting ? "Đang tạo..." : "Xác nhận tạo hóa đơn")}
            </button>
          </div>
        </form>
    </TransactionModalFrame>
  );
}
