import { useEffect, useRef, useState } from "react";
import { sendAssistantMessage } from "../services/searchService";

function AssistantIcon({ className = "h-4 w-4" }) {
  return (
    <svg
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      strokeWidth="2"
      strokeLinecap="round"
      strokeLinejoin="round"
      className={className}
      aria-hidden="true"
    >
      <path d="M21 15a2 2 0 0 1-2 2H7l-4 4V5a2 2 0 0 1 2-2h14a2 2 0 0 1 2 2z" />
      <path d="M8 9h8" />
      <path d="M8 13h5" />
    </svg>
  );
}

function SendIcon({ className = "h-4 w-4" }) {
  return (
    <svg
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      strokeWidth="2.2"
      strokeLinecap="round"
      strokeLinejoin="round"
      className={className}
      aria-hidden="true"
    >
      <path d="M5 12h14" />
      <path d="m13 6 6 6-6 6" />
    </svg>
  );
}

function CloseIcon({ className = "h-4 w-4" }) {
  return (
    <svg
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      strokeWidth="2"
      strokeLinecap="round"
      strokeLinejoin="round"
      className={className}
      aria-hidden="true"
    >
      <path d="M18 6 6 18" />
      <path d="m6 6 12 12" />
    </svg>
  );
}

const SPEC_HINTS = {
  brand: "(e.g., Dell, HP, Apple, Samsung, Any)",
  purpose: "(e.g., Office, Gaming, Regular Use)",
  "operating system": "(e.g., Windows 11, macOS)",
  processor: "(e.g., Intel i5/i7, AMD Ryzen 5/7)",
  ram: "(e.g., 8GB regular, 16GB multitasking)",
  storage: "(e.g., 256GB, 512GB SSD, 1TB)",
  "graphics card": "(e.g., Integrated for office, RTX for gaming)",
  "display size": "(e.g., 14 inch, 15.6 inch)",
  colour: "(e.g., Black, Silver, Any)",
  color: "(e.g., Black, Silver, Any)",
  gsm: "(e.g., 75 GSM, 80 GSM, 120 GSM)",
  "pack size": "(e.g., 500 sheets, 5 reams)",
  capacity: "(e.g., 500ml, 1 Litre)",
  material: "(e.g., Stainless Steel, Plastic)",
  insulation: "(e.g., Hot & Cold, Normal)",
  camera: "(e.g., 48MP, 50MP, 108MP)",
  battery: "(e.g., 5000mAh)",
  "expected quantity": "(e.g., 1, 5, 10)",
  "delivery location": "(e.g., Chennai, Coimbatore, Pan India)",
  "expected delivery date": "(e.g., Within 3 days, Flexible)",
};

function renderInlineHighlights(text) {
  const parts = String(text).split(/(\*\*[^*]+\*\*)/g);
  return parts.map((part, idx) => {
    if (part.startsWith("**") && part.endsWith("**") && part.length > 4) {
      return (
        <strong key={idx} className="font-semibold text-slate-900">
          {part.slice(2, -2)}
        </strong>
      );
    }
    return <span key={idx}>{part}</span>;
  });
}

function normalizeBulletLabel(rawItem) {
  return rawItem
    .replace(/^and\s+(?:your\s+)?/i, "")
    .replace(/^your\s+/i, "")
    .replace(/[?.!]+$/, "")
    .trim();
}

function parseAssistantBlocks(content) {
  const rawLines = String(content || "").split(/\r?\n/);
  const blocks = [];
  let currentBullets = [];

  const flushBullets = () => {
    if (currentBullets.length > 0) {
      blocks.push({ type: "bullets", items: currentBullets });
      currentBullets = [];
    }
  };

  for (const rawLine of rawLines) {
    const line = rawLine.trim();
    if (!line) {
      flushBullets();
      continue;
    }
    if (/^[•\-*]\s+/.test(line)) {
      currentBullets.push(line.replace(/^[•\-*]\s+/, ""));
      continue;
    }

    // Handle inline bullets on the same line, e.g. "...delivery details: • Expected Quantity • Delivery Location"
    if (line.includes("•")) {
      const parts = line
        .split(/\s*•\s*/)
        .map((p) => p.trim())
        .filter(Boolean);
      if (parts.length > 1) {
        flushBullets();
        const hasIntro = !line.startsWith("•");
        const intro = hasIntro ? parts[0] : null;
        const bulletItems = hasIntro ? parts.slice(1) : parts;
        if (intro) {
          blocks.push({ type: "text", text: intro });
        }
        if (bulletItems.length > 0) {
          blocks.push({ type: "bullets", items: bulletItems });
        }
        continue;
      }
    }

    // Also split inline lists like "provide the following remaining details: RAM, Storage, and Delivery Location?"
    const inlineListMatch = line.match(
      /^(.+?(?:details|following|requirements|specifications|items|missing)\s*:\s*)([^?]+?)([?.!])?$/i
    );
    if (inlineListMatch && inlineListMatch[2].includes(",")) {
      flushBullets();
      blocks.push({ type: "text", text: inlineListMatch[1].replace(/:\s*$/, "") + ":" });
      const items = inlineListMatch[2]
        .split(/,\s*(?:and\s+)?|\s+and\s+/i)
        .map(normalizeBulletLabel)
        .filter(Boolean);
      if (items.length > 0) {
        blocks.push({ type: "bullets", items });
      }
      continue;
    }

    flushBullets();
    blocks.push({ type: "text", text: line });
  }
  flushBullets();
  return blocks;
}

function FormattedAssistantContent({ content, collectedSpecs, missingFields = [] }) {
  const blocks = parseAssistantBlocks(content);
  const hasBulletBlock = blocks.some((b) => b.type === "bullets");
  if (!hasBulletBlock && Array.isArray(missingFields) && missingFields.length > 0) {
    blocks.push({ type: "bullets", items: missingFields });
  }
  const specEntries = collectedSpecs ? Object.entries(collectedSpecs) : [];

  return (
    <div className="space-y-3">
      {specEntries.length > 0 && (
        <div className="rounded-xl border border-[#99f6e4]/80 bg-[#f0fdfa] px-3 py-2">
          <p className="text-[11px] font-semibold uppercase tracking-wide text-[#0f766e]">
            Noted
          </p>
          <div className="mt-1.5 flex flex-wrap gap-1.5">
            {specEntries.map(([k, v]) => (
              <span
                key={k}
                className="inline-flex items-center gap-1 rounded-full border border-[#99f6e4] bg-white px-2.5 py-0.5 text-xs font-normal text-slate-700"
              >
                <span className="font-semibold text-[#0f766e]">{k}:</span>
                <span>{v}</span>
              </span>
            ))}
          </div>
        </div>
      )}

      <div className="space-y-2.5">
        {blocks.map((block, bIdx) => {
          if (block.type === "bullets") {
            return (
              <div
                key={bIdx}
                className="flex flex-wrap gap-1.5"
              >
                {block.items.map((text, i) => {
                  const mainLabel = text
                    .replace(/\s*\([^)]*\)\s*/g, " ")
                    .replace(/[:?]+$/, "")
                    .trim();
                  return (
                    <span
                      key={i}
                      className="inline-flex items-center gap-1.5 rounded-full border border-slate-200/80 bg-slate-50 px-3 py-1 text-xs font-semibold text-slate-800"
                    >
                      <span className="h-1.5 w-1.5 shrink-0 rounded-full bg-teal-500" />
                      <span>{renderInlineHighlights(mainLabel)}</span>
                    </span>
                  );
                })}
              </div>
            );
          }

          const line = block.text;
          const isShortHeading = line.endsWith(":") && line.length <= 45;
          return (
            <p
              key={bIdx}
              className={
                isShortHeading
                  ? "text-sm font-semibold text-slate-900"
                  : "text-sm font-normal leading-relaxed text-slate-700"
              }
            >
              {renderInlineHighlights(line)}
            </p>
          );
        })}
      </div>
    </div>
  );
}

export default function ProcurementAssistant({
  open,
  onOpenChange,
  currentQuery,
  resolvedCategory,
  targetSpecKeys,
  initialAnalysis,
  onApplyRefinedSearch,
  hasCompareBar,
  fullPageMode = false,
}) {
  const [messages, setMessages] = useState([]);
  const [input, setInput] = useState("");
  const [sending, setSending] = useState(false);
  const [initializedForKey, setInitializedForKey] = useState("");
  const scrollRef = useRef(null);

  const effectiveSpecKeys =
    initialAnalysis?.targetSpecKeys?.length > 0
      ? initialAnalysis.targetSpecKeys
      : targetSpecKeys || [];

  const dynamicPlaceholder =
    effectiveSpecKeys.length > 0
      ? `Share ${effectiveSpecKeys.slice(0, 3).join(", ")}, budget, or reply...`
      : "Share your preferences, budget, or delivery details...";

  useEffect(() => {
    if (scrollRef.current) {
      scrollRef.current.scrollTop = scrollRef.current.scrollHeight;
    }
  }, [messages, open, sending]);

  useEffect(() => {
    if (!open || !currentQuery) return;
    const trimmed = currentQuery.trim();
    const analysisKey = initialAnalysis
      ? `${trimmed}|pre|${initialAnalysis.reply?.slice(0, 24) || ""}`
      : `${trimmed}|post`;

    if (!trimmed || initializedForKey === analysisKey) return;
    setInitializedForKey(analysisKey);

    if (initialAnalysis) {
      setMessages([
        {
          role: "assistant",
          content: initialAnalysis.reply,
          suggestedReplies: initialAnalysis.suggestedReplies || [],
          collectedSpecs:
            initialAnalysis.detectedSpecs &&
              Object.keys(initialAnalysis.detectedSpecs).length > 0
              ? initialAnalysis.detectedSpecs
              : null,
          missingFields: initialAnalysis.missingFields || [],
          refinedQuery: null,
        },
      ]);
      return;
    }

    let cancelled = false;
    async function bootstrapForQuery() {
      setSending(true);
      try {
        const res = await sendAssistantMessage({
          currentQuery: trimmed,
          history: [],
          message: `Ask only for missing specifications, expected quantity, delivery location, and expected delivery date for ${trimmed}`,
          resolvedCategory,
          targetSpecKeys,
        });
        if (cancelled) return;
        setMessages([
          {
            role: "assistant",
            content: res.reply,
            suggestedReplies: res.suggestedReplies || [],
            collectedSpecs: res.collectedSpecs || null,
            refinedQuery: res.refinedQuery || null,
          },
        ]);
      } catch {
        if (cancelled) return;
        setMessages([
          {
            role: "assistant",
            content: `Share your missing specifications, expected quantity, delivery location, and expected delivery date for "${trimmed}".`,
            suggestedReplies: [],
            collectedSpecs: null,
            refinedQuery: null,
          },
        ]);
      } finally {
        if (!cancelled) setSending(false);
      }
    }

    bootstrapForQuery();
    return () => {
      cancelled = true;
    };
  }, [open, currentQuery, resolvedCategory, targetSpecKeys, initialAnalysis, initializedForKey]);

  async function submitMessage(rawText) {
    const text = rawText.trim();
    if (!text || sending) return;

    const historyPayload = messages.map((m) => ({
      role: m.role,
      content: m.content,
    }));

    const accumulatedSpecs = {
      ...(initialAnalysis?.detectedSpecs || {}),
    };
    for (const m of messages) {
      if (m.collectedSpecs) {
        Object.assign(accumulatedSpecs, m.collectedSpecs);
      }
    }

    setMessages((prev) => [
      ...prev,
      {
        role: "user",
        content: text,
        suggestedReplies: [],
        collectedSpecs: null,
        refinedQuery: null,
      },
    ]);
    setInput("");
    setSending(true);

    try {
      const res = await sendAssistantMessage({
        currentQuery: currentQuery || "",
        history: historyPayload,
        message: text,
        resolvedCategory: initialAnalysis?.category || resolvedCategory,
        targetSpecKeys: effectiveSpecKeys,
        knownSpecs: accumulatedSpecs,
      });

      setMessages((prev) => [
        ...prev,
        {
          role: "assistant",
          content: res.reply,
          suggestedReplies: res.suggestedReplies || [],
          collectedSpecs: res.collectedSpecs || null,
          refinedQuery: res.refinedQuery || null,
        },
      ]);

      if (res.readyToSearch && res.refinedQuery) {
        onApplyRefinedSearch({
          refinedQuery: res.refinedQuery,
          requiredSpecs: res.collectedSpecs || {},
          orderQuantity: res.expectedQuantity || 1,
          deliveryLocation: res.deliveryLocation || null,
          expectedDeliveryDate: res.expectedDeliveryDate || null,
        });
      }
    } catch (err) {
      setMessages((prev) => [
        ...prev,
        {
          role: "assistant",
          content: err.message || "Unable to reach the assistant right now. Please try again.",
          suggestedReplies: [],
          collectedSpecs: null,
          refinedQuery: null,
        },
      ]);
    } finally {
      setSending(false);
    }
  }

  function handleReset() {
    setInitializedForKey("");
    setMessages([
      {
        role: "assistant",
        content: currentQuery
          ? `Share your preferred specifications, expected quantity, delivery location, and expected delivery date for "${currentQuery}".`
          : "Tell me what product you are looking for and your preferred specifications.",
        suggestedReplies: [],
        collectedSpecs: null,
        refinedQuery: null,
      },
    ]);
  }

  const bottomOffsetClass = hasCompareBar ? "bottom-22" : "bottom-6";

  if (!open) {
    return null;
  }

  const containerClass = fullPageMode
    ? "animate-fade-up mx-auto mt-2 flex max-h-[78vh] w-full max-w-3xl flex-col overflow-hidden rounded-3xl border border-slate-200/90 bg-white shadow-[0_18px_50px_rgba(15,23,42,0.08)]"
    : `animate-pop-in fixed right-5 ${bottomOffsetClass} z-50 flex max-h-[80vh] w-[420px] max-w-[calc(100vw-2.5rem)] flex-col overflow-hidden rounded-3xl border border-slate-200/90 bg-white shadow-[0_22px_55px_rgba(15,23,42,0.22)]`;

  return (
    <aside
      aria-label="Requirement assistant"
      className={containerClass}
    >
      {!fullPageMode && (
        <div className="flex items-center justify-end gap-2 border-b border-slate-200/80 bg-[#f8fffe] px-4 py-2.5">
          <button
            type="button"
            onClick={() => onOpenChange(false)}
            aria-label="Close assistant"
            className="rounded-full p-1.5 text-slate-400 transition-colors hover:bg-slate-100 hover:text-slate-700"
          >
            <CloseIcon className="h-4 w-4" />
          </button>
        </div>
      )}

      <div ref={scrollRef} className="min-h-0 flex-1 space-y-4 overflow-y-auto bg-slate-50/40 p-5">
        {messages.map((msg, idx) => {
          const isUser = msg.role === "user";
          return (
            <div
              key={idx}
              className={`flex flex-col ${isUser ? "items-end" : "items-start"}`}
            >
              <div
                className={`max-w-[90%] rounded-2xl px-4 py-3 text-sm leading-relaxed ${isUser
                  ? "rounded-br-sm bg-teal-500 font-medium text-white shadow-xs whitespace-pre-line"
                  : "rounded-bl-sm border border-slate-200/90 bg-white font-medium text-slate-700 shadow-xs"
                  }`}
              >
                {isUser ? (
                  msg.content
                ) : (
                  <FormattedAssistantContent
                    content={msg.content}
                    collectedSpecs={msg.collectedSpecs}
                    missingFields={msg.missingFields}
                  />
                )}
              </div>

              {!isUser &&
                idx === messages.length - 1 &&
                !sending &&
                messages.some((m) => m.role === "user") &&
                !msg.refinedQuery && (
                  <button
                    type="button"
                    onClick={() => submitMessage("Skip for now")}
                    className="mt-2.5 inline-flex items-center rounded-full border border-[#99f6e4] bg-[#f0fdfa] px-4 py-1.5 text-xs font-bold text-[#0f766e] transition-colors hover:border-[#14b8a6] hover:bg-[#ccfbf1]/50"
                  >
                    Skip for now
                  </button>
                )}
            </div>
          );
        })}

        {sending && (
          <div className="flex items-start">
            <div className="inline-flex items-center gap-2 rounded-2xl rounded-bl-sm border border-slate-200 bg-white px-4 py-3 text-sm font-medium text-slate-500 shadow-xs">
              <span className="h-3.5 w-3.5 animate-spin rounded-full border-2 border-[#99f6e4] border-t-[#14b8a6]" />
              <span>Checking requirements...</span>
            </div>
          </div>
        )}
      </div>

      <form
        onSubmit={(e) => {
          e.preventDefault();
          submitMessage(input);
        }}
        className="flex items-center gap-2.5 border-t border-slate-200/80 bg-white p-4"
      >
        <input
          type="text"
          value={input}
          onChange={(e) => setInput(e.target.value)}
          placeholder={dynamicPlaceholder}
          maxLength={500}
          className="min-w-0 flex-1 rounded-full border border-slate-200 bg-slate-50 px-4 py-2.5 text-sm font-medium text-slate-900 placeholder:text-slate-400 focus:border-[#14b8a6] focus:bg-white focus:outline-none"
        />
        <button
          type="submit"
          disabled={sending || !input.trim()}
          aria-label="Send message"
          className="flex h-10 w-10 shrink-0 items-center justify-center rounded-full bg-[#14b8a6] text-white transition-colors hover:bg-[#0d9488] disabled:cursor-not-allowed disabled:opacity-45"
        >
          <SendIcon className="h-4 w-4" />
        </button>
      </form>
    </aside>
  );
}
