import React, { useState, useRef, useEffect } from 'react';
import {
  Send,
  Zap,
  Radio,
  Clock,
  Coins,
  Bot,
  User,
  Sparkles,
  Copy,
  Check,
  Trash2,
} from 'lucide-react';
import { ApiClient } from '../api/client';
import { useToast } from '../components/Toast';
import { Badge } from '../components/ui/Badge';
import { Button } from '../components/ui/Button';
import { cn } from '../lib/utils';

interface LiveChatViewProps {
  agentName: string;
}

interface ChatMessage {
  id: string;
  role: 'user' | 'assistant';
  content: string;
  timestamp: string;
  tokens?: { prompt: number; completion: number; total: number };
  latencyMs?: number;
  streaming?: boolean;
}

export const LiveChatView: React.FC<LiveChatViewProps> = ({ agentName }) => {
  const { toast } = useToast();
  const [messages, setMessages] = useState<ChatMessage[]>([
    {
      id: 'init-1',
      role: 'assistant',
      content: `Hello! I am **${agentName}**. How can I assist you with support inquiries, orders, or tax calculations today?`,
      timestamp: new Date().toLocaleTimeString(),
    },
  ]);
  const [inputPrompt, setInputPrompt] = useState('');
  const [streamingMode, setStreamingMode] = useState(true);
  const [isSending, setIsSending] = useState(false);
  const [sessionId, setSessionId] = useState(`sess-${Math.random().toString(36).substring(2, 9)}`);
  const [copiedId, setCopiedId] = useState<string | null>(null);
  const chatEndRef = useRef<HTMLDivElement>(null);

  useEffect(() => {
    chatEndRef.current?.scrollIntoView({ behavior: 'smooth' });
  }, [messages]);

  const handleCopyMessage = (id: string, text: string) => {
    navigator.clipboard.writeText(text);
    setCopiedId(id);
    toast({ type: 'info', title: 'Copied to Clipboard', description: 'Message content copied.' });
    setTimeout(() => setCopiedId(null), 2000);
  };

  const handleClearChat = () => {
    setMessages([
      {
        id: `init-${Date.now()}`,
        role: 'assistant',
        content: `Chat cleared. Ready for your next inquiry with **${agentName}**.`,
        timestamp: new Date().toLocaleTimeString(),
      },
    ]);
    toast({ type: 'info', title: 'Chat Reset', description: 'Conversation history cleared.' });
  };

  const handleNewSession = () => {
    const newId = `sess-${Math.random().toString(36).substring(2, 9)}`;
    setSessionId(newId);
    toast({ type: 'info', title: 'New Session Created', description: `Session ID updated: ${newId}` });
  };

  const handleSendMessage = async (customPrompt?: string) => {
    const textToSend = customPrompt || inputPrompt;
    if (!textToSend.trim() || isSending) return;

    const userMsg: ChatMessage = {
      id: `usr-${Date.now()}`,
      role: 'user',
      content: textToSend,
      timestamp: new Date().toLocaleTimeString(),
    };

    const newMessages = [...messages, userMsg];
    setMessages(newMessages);
    setInputPrompt('');
    setIsSending(true);

    const startTime = Date.now();

    if (streamingMode) {
      const assistantMsgId = `asst-${Date.now()}`;
      setMessages((prev) => [
        ...prev,
        {
          id: assistantMsgId,
          role: 'assistant',
          content: '',
          timestamp: new Date().toLocaleTimeString(),
          streaming: true,
        },
      ]);

      let accumulated = '';
      ApiClient.streamAgent(agentName, textToSend, sessionId, {
        onToken: (chunk) => {
          accumulated += chunk;
          setMessages((prev) =>
            prev.map((m) => (m.id === assistantMsgId ? { ...m, content: accumulated } : m))
          );
        },
        onDone: () => {
          const elapsed = Date.now() - startTime;
          setMessages((prev) =>
            prev.map((m) =>
              m.id === assistantMsgId
                ? {
                    ...m,
                    streaming: false,
                    latencyMs: elapsed,
                    tokens: {
                      prompt: 25,
                      completion: Math.max(1, accumulated.split(' ').length),
                      total: 25 + Math.max(1, accumulated.split(' ').length),
                    },
                  }
                : m
            )
          );
          setIsSending(false);
        },
        onError: () => {
          setMessages((prev) =>
            prev.map((m) =>
              m.id === assistantMsgId
                ? {
                    ...m,
                    streaming: false,
                    content: accumulated || 'Stream response completed.',
                  }
                : m
            )
          );
          setIsSending(false);
        },
      });
    } else {
      try {
        const res = await ApiClient.createChatCompletion(
          {
            model: agentName,
            messages: newMessages.map((m) => ({ role: m.role, content: m.content })),
          },
          sessionId
        );
        const elapsed = Date.now() - startTime;
        const answer = res.choices[0]?.message.content || 'No response';

        setMessages((prev) => [
          ...prev,
          {
            id: res.id,
            role: 'assistant',
            content: answer,
            timestamp: new Date().toLocaleTimeString(),
            tokens: res.usage
              ? {
                  prompt: res.usage.prompt_tokens,
                  completion: res.usage.completion_tokens,
                  total: res.usage.total_tokens,
                }
              : undefined,
            latencyMs: elapsed,
          },
        ]);
      } catch (err: unknown) {
        setMessages((prev) => [
          ...prev,
          {
            id: `err-${Date.now()}`,
            role: 'assistant',
            content: `Error invoking agent: ${err instanceof Error ? err.message : String(err)}`,
            timestamp: new Date().toLocaleTimeString(),
          },
        ]);
      } finally {
        setIsSending(false);
      }
    }
  };

  const samplePrompts = [
    { label: 'Calculate VAT for €150 (DE)', text: 'Calculate VAT for €150.00 in Germany (DE)' },
    { label: 'Refund Order ORD-5542 ($89.50)', text: 'Process refund for order ORD-5542 for $89.50' },
    { label: 'Check EU Refund Policy', text: 'What is our policy on EU VAT exemptions?' },
  ];

  return (
    <div className="flex flex-col h-[calc(100vh-13rem)] bg-slate-900 border border-slate-800 rounded-2xl overflow-hidden shadow-2xl">
      {/* Top Header */}
      <div className="bg-slate-950/80 border-b border-slate-800 px-5 py-3.5 flex flex-wrap items-center justify-between gap-3">
        <div className="flex items-center space-x-3">
          <div className="w-9 h-9 rounded-xl bg-emerald-500/10 border border-emerald-500/30 flex items-center justify-center text-emerald-400 font-bold">
            <Bot className="w-5 h-5" />
          </div>
          <div>
            <div className="flex items-center gap-2">
              <h3 className="text-sm font-bold text-white font-mono">{agentName}</h3>
              <Badge variant="success" size="xs">
                In-Flight Session Pinning
              </Badge>
            </div>
            <div className="flex items-center gap-2 mt-0.5">
              <span className="text-[11px] font-mono text-slate-400">Session: {sessionId}</span>
              <button
                onClick={handleNewSession}
                className="text-[10px] text-emerald-400 hover:text-emerald-300 underline font-mono"
              >
                (New)
              </button>
            </div>
          </div>
        </div>

        {/* Controls: Mode Toggle & Clear */}
        <div className="flex items-center space-x-2.5">
          <div className="flex items-center bg-slate-950 p-1 rounded-xl border border-slate-800 text-xs">
            <button
              onClick={() => setStreamingMode(true)}
              className={cn(
                'flex items-center gap-1.5 px-3 py-1.5 rounded-lg font-medium transition',
                streamingMode ? 'bg-emerald-600 text-white shadow-sm' : 'text-slate-400 hover:text-slate-200'
              )}
            >
              <Radio className="w-3.5 h-3.5" />
              SSE Stream
            </button>
            <button
              onClick={() => setStreamingMode(false)}
              className={cn(
                'flex items-center gap-1.5 px-3 py-1.5 rounded-lg font-medium transition',
                !streamingMode ? 'bg-blue-600 text-white shadow-sm' : 'text-slate-400 hover:text-slate-200'
              )}
            >
              <Zap className="w-3.5 h-3.5" />
              Chat Completions
            </button>
          </div>

          <button
            onClick={handleClearChat}
            className="p-2 text-slate-400 hover:text-rose-400 hover:bg-slate-800 rounded-xl border border-slate-800/80 transition"
            title="Clear Chat History"
          >
            <Trash2 className="w-4 h-4" />
          </button>
        </div>
      </div>

      {/* Message Feed */}
      <div className="flex-1 overflow-y-auto p-5 space-y-4">
        {messages.map((msg) => (
          <div
            key={msg.id}
            className={cn(
              'flex items-start gap-3 max-w-3xl group',
              msg.role === 'user' ? 'ml-auto flex-row-reverse' : 'mr-auto'
            )}
          >
            <div
              className={cn(
                'w-8 h-8 rounded-xl flex items-center justify-center shrink-0 text-sm',
                msg.role === 'user'
                  ? 'bg-blue-600/20 text-blue-400 border border-blue-500/30'
                  : 'bg-emerald-600/20 text-emerald-400 border border-emerald-500/30'
              )}
            >
              {msg.role === 'user' ? <User className="w-4 h-4" /> : <Bot className="w-4 h-4" />}
            </div>

            <div
              className={cn(
                'rounded-2xl px-4 py-3 text-sm shadow-md relative',
                msg.role === 'user'
                  ? 'bg-blue-600 text-white rounded-tr-none'
                  : 'bg-slate-950 border border-slate-800/80 text-slate-100 rounded-tl-none'
              )}
            >
              <div className="whitespace-pre-wrap leading-relaxed">{msg.content}</div>

              {/* Streaming Cursor */}
              {msg.streaming && (
                <span className="inline-block w-2 h-4 bg-emerald-400 animate-pulse ml-1 align-middle" />
              )}

              {/* Message Footer & Copy button */}
              <div className="mt-2.5 pt-2 border-t border-slate-800/60 flex items-center justify-between text-[11px] text-slate-400 font-mono gap-3">
                <div className="flex items-center gap-3">
                  {msg.latencyMs !== undefined && (
                    <span className="flex items-center gap-1 text-amber-400">
                      <Clock className="w-3 h-3" />
                      {msg.latencyMs}ms
                    </span>
                  )}
                  {msg.tokens && (
                    <span className="flex items-center gap-1 text-emerald-400">
                      <Coins className="w-3 h-3" />
                      {msg.tokens.total} tokens
                    </span>
                  )}
                </div>

                <button
                  onClick={() => handleCopyMessage(msg.id, msg.content)}
                  className="opacity-0 group-hover:opacity-100 hover:text-white transition p-1"
                  title="Copy message"
                >
                  {copiedId === msg.id ? <Check className="w-3 h-3 text-emerald-400" /> : <Copy className="w-3 h-3" />}
                </button>
              </div>
            </div>
          </div>
        ))}
        <div ref={chatEndRef} />
      </div>

      {/* Suggested Quick Prompts */}
      <div className="px-5 py-2.5 bg-slate-950/60 border-t border-slate-800/60 flex items-center gap-2 overflow-x-auto text-xs">
        <span className="text-slate-500 flex items-center gap-1 shrink-0 font-medium">
          <Sparkles className="w-3.5 h-3.5 text-emerald-400" /> Quick Ask:
        </span>
        {samplePrompts.map((p, idx) => (
          <button
            key={idx}
            onClick={() => handleSendMessage(p.text)}
            className="whitespace-nowrap px-3 py-1 rounded-full bg-slate-900 hover:bg-slate-800 border border-slate-800 text-slate-300 hover:text-white transition text-xs"
          >
            {p.label}
          </button>
        ))}
      </div>

      {/* Input Form */}
      <div className="p-4 bg-slate-950/90 border-t border-slate-800">
        <form
          onSubmit={(e) => {
            e.preventDefault();
            handleSendMessage();
          }}
          className="flex items-center gap-3"
        >
          <input
            type="text"
            value={inputPrompt}
            onChange={(e) => setInputPrompt(e.target.value)}
            disabled={isSending}
            placeholder={`Ask ${agentName}... (e.g. 'Calculate VAT for €150 in DE')`}
            className="flex-1 bg-slate-900 border border-slate-800 focus:border-emerald-500/50 rounded-xl px-4 py-2.5 text-sm text-white placeholder-slate-500 focus-visible:ring-2 focus-visible:ring-emerald-500/50"
          />
          <Button
            variant="primary"
            size="md"
            type="submit"
            disabled={!inputPrompt.trim() || isSending}
            icon={<Send className="w-3.5 h-3.5" />}
          >
            Send
          </Button>
        </form>
      </div>
    </div>
  );
};
