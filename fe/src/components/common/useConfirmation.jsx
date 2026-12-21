import React, { useCallback, useEffect, useId, useRef, useState } from "react";
import { createPortal } from "react-dom";
import { CircleAlert } from "lucide-react";

function ConfirmationPopup({ options, onChoose }) {
  const headingId = useId();
  const messageId = useId();
  const panel = useRef(null);
  const cancel = useRef(null);
  useEffect(() => {
    const previousFocus = document.activeElement;
    const previousOverflow = document.body.style.overflow;
    document.body.style.overflow = "hidden";
    cancel.current?.focus();
    function keydown(event) {
      if (event.key === "Escape") { event.preventDefault(); onChoose(false); }
      if (event.key !== "Tab") return;
      const buttons = panel.current?.querySelectorAll("button");
      if (!buttons?.length) return;
      const first = buttons[0], last = buttons[buttons.length - 1];
      if (event.shiftKey && document.activeElement === first) { event.preventDefault(); last.focus(); }
      else if (!event.shiftKey && document.activeElement === last) { event.preventDefault(); first.focus(); }
    }
    document.addEventListener("keydown", keydown, true);
    return () => {
      document.body.style.overflow = previousOverflow;
      document.removeEventListener("keydown", keydown, true);
      if (previousFocus?.isConnected) previousFocus.focus();
    };
  }, [onChoose]);
  return createPortal(<div className="fixed inset-0 z-[100] flex items-center justify-center bg-slate-900/50 backdrop-blur-sm p-4"
    onClick={(event) => { if (event.target === event.currentTarget) onChoose(false); }}>
    <section ref={panel} role="alertdialog" aria-modal="true" aria-labelledby={headingId} aria-describedby={messageId}
      className="w-full max-w-md rounded-2xl border border-slate-200 bg-white p-5 sm:p-6 shadow-2xl max-h-[90dvh] overflow-y-auto">
      <div className={`mb-4 flex h-11 w-11 items-center justify-center rounded-xl ${options.danger ? "bg-rose-50 text-rose-600" : "bg-indigo-50 text-indigo-600"}`}><CircleAlert className="h-6 w-6" aria-hidden="true" /></div>
      <h2 id={headingId} className="text-lg font-bold text-slate-900">{options.title || "Xác nhận thao tác"}</h2>
      <p id={messageId} className="mt-2 text-sm leading-relaxed text-slate-600 whitespace-pre-line">{options.message}</p>
      <div className="mt-6 flex justify-end gap-3">
        <button ref={cancel} type="button" onClick={() => onChoose(false)} className="rounded-xl border border-slate-200 px-4 py-2 text-sm font-semibold text-slate-700 hover:bg-slate-50 focus-visible:outline-2 focus-visible:outline-indigo-500">Hủy</button>
        <button type="button" onClick={() => onChoose(true)} className={`rounded-xl px-4 py-2 text-sm font-semibold text-white focus-visible:outline-2 focus-visible:outline-offset-2 ${options.danger ? "bg-rose-600 hover:bg-rose-700 focus-visible:outline-rose-500" : "bg-indigo-600 hover:bg-indigo-700 focus-visible:outline-indigo-500"}`}>{options.confirmLabel || "Xác nhận"}</button>
      </div>
    </section>
  </div>, document.body);
}

export default function useConfirmation() {
  const [options, setOptions] = useState(null);
  const resolver = useRef(null);
  const confirmAction = useCallback((message, settings = {}) => {
    if (resolver.current) return Promise.resolve(false);
    return new Promise((resolve) => {
      resolver.current = resolve;
      setOptions({ ...settings, message });
    });
  }, []);
  const choose = useCallback((accepted) => {
    const resolve = resolver.current;
    resolver.current = null;
    setOptions(null);
    resolve?.(accepted);
  }, []);
  useEffect(() => () => { resolver.current?.(false); resolver.current = null; }, []);
  return { confirmAction, confirmationPopup: options ? <ConfirmationPopup options={options} onChoose={choose} /> : null };
}
