import { useCallback, useEffect, useRef, useState } from "react";
import type { FormEvent } from "react";
import {
    Check,
    MessageSquareText,
    Pencil,
    Plus,
    Send,
    Trash2,
    X,
} from "lucide-react";
import {
    createConversation,
    generateMessage,
    deleteConversation,
    listConversations,
    listMessages,
    renameConversation,
    type Conversation,
    type Message,
} from "../services/conversationApi";
import { ApiError, type AccessTokenProvider } from "../services/apiClient";

async function allConversations(
    getAccessToken: AccessTokenProvider,
): Promise<Conversation[]> {
    const firstPage = await listConversations(getAccessToken);
    const pages = [];
    for (let page = 1; page < firstPage.page.totalPages; page += 1) {
        pages.push(await listConversations(getAccessToken, page));
    }
    return [firstPage, ...pages].flatMap((page) => page.data);
}

async function allMessages(
    conversationId: string,
    getAccessToken: AccessTokenProvider,
): Promise<Message[]> {
    const firstPage = await listMessages(conversationId, getAccessToken);
    const pages = [];
    for (let page = 1; page < firstPage.page.totalPages; page += 1) {
        pages.push(await listMessages(conversationId, getAccessToken, page));
    }
    return [firstPage, ...pages].flatMap((page) => page.data);
}

function updatedLabel(value: string): string {
    return `Updated ${new Intl.DateTimeFormat(undefined, {
        month: "short",
        day: "numeric",
    }).format(new Date(value))}`;
}

export function ConversationWorkspace({
    getAccessToken,
    onAuthenticationExpired,
}: {
    getAccessToken: AccessTokenProvider;
    onAuthenticationExpired(): void;
}) {
    const [conversations, setConversations] = useState<Conversation[]>([]);
    const [activeConversation, setActiveConversation] =
        useState<Conversation | null>(null);
    const [messages, setMessages] = useState<Message[]>([]);
    const [newTitle, setNewTitle] = useState("New conversation");
    const [draft, setDraft] = useState("");
    const [editingId, setEditingId] = useState<string | null>(null);
    const [editingTitle, setEditingTitle] = useState("");
    const [loadingConversations, setLoadingConversations] = useState(true);
    const [loadingMessages, setLoadingMessages] = useState(false);
    const [pending, setPending] = useState<string | null>(null);
    const retryKey = useRef<{ conversationId: string; content: string; key: string } | null>(null);
    const [error, setError] = useState<string | null>(null);

    const run = useCallback(
        async <T,>(operation: () => Promise<T>): Promise<T | null> => {
            try {
                setError(null);
                return await operation();
            } catch (cause) {
                if (cause instanceof ApiError && cause.status === 401) {
                    onAuthenticationExpired();
                    return null;
                }
                setError(
                    cause instanceof Error
                        ? cause.message
                        : "The conversation request failed.",
                );
                return null;
            }
        },
        [onAuthenticationExpired],
    );

    const refreshList = useCallback(async () => {
        const results = await allConversations(getAccessToken);
        setConversations(results);
        return results;
    }, [getAccessToken]);

    const loadMessages = useCallback(
        async (conversationId: string) => {
            setLoadingMessages(true);
            const result = await run(() =>
                allMessages(conversationId, getAccessToken),
            );
            if (result) setMessages(result);
            else setMessages([]);
            setLoadingMessages(false);
        },
        [getAccessToken, run],
    );

    useEffect(() => {
        let active = true;
        void Promise.resolve()
            .then(() =>
                run(async () => {
                    const results = await allConversations(getAccessToken);
                    if (!active) return results;
                    setConversations(results);
                    if (results[0]) {
                        setActiveConversation(results[0]);
                        setLoadingMessages(true);
                        const history = await allMessages(
                            results[0].conversationId,
                            getAccessToken,
                        );
                        if (active) setMessages(history);
                        if (active) setLoadingMessages(false);
                    }
                    return results;
                }),
            )
            .finally(() => {
                if (active) setLoadingConversations(false);
            });
        return () => {
            active = false;
        };
    }, [getAccessToken, run]);

    async function chooseConversation(conversation: Conversation) {
        setActiveConversation(conversation);
        setMessages([]);
        await loadMessages(conversation.conversationId);
    }

    async function handleCreate(event: FormEvent<HTMLFormElement>) {
        event.preventDefault();
        const title = newTitle.trim();
        if (!title || pending) return;
        setPending("create");
        const created = await run(() => createConversation(title, getAccessToken));
        if (created) {
            setActiveConversation(created);
            setMessages([]);
            setNewTitle("");
            const updated = await run(refreshList);
            if (updated) setConversations(updated);
        }
        setPending(null);
    }

    async function handleRename(conversation: Conversation) {
        const title = editingTitle.trim();
        if (!title || pending) return;
        setPending(`rename:${conversation.conversationId}`);
        const updated = await run(() =>
            renameConversation(conversation.conversationId, title, getAccessToken),
        );
        if (updated) {
            setActiveConversation(updated);
            setConversations((current) =>
                current.map((item) =>
                    item.conversationId === updated.conversationId
                        ? { ...item, ...updated }
                        : item,
                ),
            );
            setEditingId(null);
        }
        setPending(null);
    }

    async function handleDelete(conversation: Conversation) {
        if (
            pending ||
            !window.confirm(`Delete “${conversation.title}” and its messages?`)
        ) {
            return;
        }
        setPending(`delete:${conversation.conversationId}`);
        const deleted = await run(() =>
            deleteConversation(conversation.conversationId, getAccessToken),
        );
        if (deleted !== null) {
            const remaining = conversations.filter(
                (item) => item.conversationId !== conversation.conversationId,
            );
            setConversations(remaining);
            if (activeConversation?.conversationId === conversation.conversationId) {
                setActiveConversation(remaining[0] ?? null);
                setMessages([]);
                if (remaining[0]) await loadMessages(remaining[0].conversationId);
            }
        }
        setPending(null);
    }

    async function handleSend(event: FormEvent<HTMLFormElement>) {
        event.preventDefault();
        const content = draft.trim();
        if (!content || !activeConversation || pending) return;
        setPending("send");
        const prior = retryKey.current;
        const key = prior?.conversationId === activeConversation.conversationId && prior.content === content
            ? prior.key
            : crypto.randomUUID();
        retryKey.current = { conversationId: activeConversation.conversationId, content, key };
        const generated = await run(() =>
            generateMessage(activeConversation.conversationId, content, key, getAccessToken),
        );
        if (generated) {
            retryKey.current = null;
            setMessages((current) => [...current, generated.userMessage, generated.assistantMessage]);
            setDraft("");
            const updated = await run(refreshList);
            if (updated) {
                setConversations(updated);
                const currentConversation = updated.find(
                    (item) => item.conversationId === activeConversation.conversationId,
                );
                if (currentConversation) setActiveConversation(currentConversation);
            }
        }
        setPending(null);
    }

    return (
        <section className="conversation-workspace" aria-label="Conversations">
            <aside className="conversation-sidebar" aria-label="Conversation list">
                <div className="conversation-sidebar-heading">
                    <div>
                        <h2>Conversations</h2>
                        <p>Private to your account</p>
                    </div>
                </div>
                <form className="new-conversation-form" onSubmit={handleCreate}>
                    <label className="sr-only" htmlFor="new-conversation-title">
                        New conversation title
                    </label>
                    <input
                        id="new-conversation-title"
                        maxLength={200}
                        onChange={(event) => setNewTitle(event.target.value)}
                        placeholder="Conversation title"
                        value={newTitle}
                    />
                    <button
                        aria-label="Create conversation"
                        className="button button--primary conversation-create-button"
                        disabled={pending !== null || !newTitle.trim()}
                        type="submit"
                    >
                        <Plus aria-hidden="true" size={16} />
                        <span>New conversation</span>
                    </button>
                </form>

                <div className="conversation-list" aria-live="polite">
                    {loadingConversations ? (
                        <p className="conversation-list-status">Loading conversations…</p>
                    ) : conversations.length === 0 ? (
                        <p className="conversation-list-status">Your conversations will appear here.</p>
                    ) : (
                        conversations.map((conversation) => (
                            <div
                                className={`conversation-list-row${activeConversation?.conversationId === conversation.conversationId ? " conversation-list-row--active" : ""}`}
                                key={conversation.conversationId}
                            >
                                {editingId === conversation.conversationId ? (
                                    <form
                                        className="conversation-rename-form"
                                        onSubmit={(event) => {
                                            event.preventDefault();
                                            void handleRename(conversation);
                                        }}
                                    >
                                        <label className="sr-only" htmlFor={`rename-${conversation.conversationId}`}>
                                            Rename conversation
                                        </label>
                                        <input
                                            autoFocus
                                            id={`rename-${conversation.conversationId}`}
                                            maxLength={200}
                                            onChange={(event) => setEditingTitle(event.target.value)}
                                            value={editingTitle}
                                        />
                                        <button aria-label="Save conversation title" className="icon-button" disabled={pending !== null} type="submit">
                                            <Check aria-hidden="true" size={15} />
                                        </button>
                                        <button aria-label="Cancel rename" className="icon-button" onClick={() => setEditingId(null)} type="button">
                                            <X aria-hidden="true" size={15} />
                                        </button>
                                    </form>
                                ) : (
                                    <>
                                        <button
                                            aria-current={activeConversation?.conversationId === conversation.conversationId ? "page" : undefined}
                                            className="conversation-select"
                                            onClick={() => void chooseConversation(conversation)}
                                            type="button"
                                        >
                                            <span className="conversation-select-title">{conversation.title}</span>
                                            <span className="conversation-updated">{updatedLabel(conversation.updatedAt)}</span>
                                        </button>
                                        <button
                                            aria-label={`Rename ${conversation.title}`}
                                            className="icon-button conversation-action"
                                            disabled={pending !== null}
                                            onClick={() => {
                                                setEditingId(conversation.conversationId);
                                                setEditingTitle(conversation.title);
                                            }}
                                            type="button"
                                        >
                                            <Pencil aria-hidden="true" size={14} />
                                        </button>
                                        <button
                                            aria-label={`Delete ${conversation.title}`}
                                            className="icon-button conversation-action conversation-action--danger"
                                            disabled={pending !== null}
                                            onClick={() => void handleDelete(conversation)}
                                            type="button"
                                        >
                                            <Trash2 aria-hidden="true" size={14} />
                                        </button>
                                    </>
                                )}
                            </div>
                        ))
                    )}
                </div>
            </aside>

            <div className="conversation-thread">
                {error && <div className="conversation-error" role="alert">{error}</div>}
                {activeConversation ? (
                    <>
                        <header className="conversation-thread-heading">
                            <div>
                                <p className="eyebrow">PRIVATE CONVERSATION</p>
                                <h2>{activeConversation.title}</h2>
                            </div>
                            <span className="message-count">{activeConversation.messageCount} messages</span>
                        </header>
                        <div className="message-history" aria-live="polite">
                            {loadingMessages ? (
                                <p className="message-state">Loading message history…</p>
                            ) : messages.length === 0 ? (
                                <div className="message-empty-state">
                                    <div className="empty-icon"><MessageSquareText aria-hidden="true" size={19} /></div>
                                    <h3>Start the conversation</h3>
                                    <p>Your messages and assistant replies are saved to your private workspace.</p>
                                </div>
                            ) : (
                                messages.map((message) => (
                                    <article className="message-item" key={message.messageId}>
                                        <div className="message-item-heading">
                                            <strong>{message.role === "USER" ? "You" : message.role}</strong>
                                            <time dateTime={message.createdAt}>{new Intl.DateTimeFormat(undefined, { hour: "numeric", minute: "2-digit" }).format(new Date(message.createdAt))}</time>
                                        </div>
                                        <p>{message.content}</p>
                                    </article>
                                ))
                            )}
                        </div>
                        <form className="message-composer" onSubmit={handleSend}>
                            <label className="sr-only" htmlFor="message-content">Message</label>
                            <textarea
                                id="message-content"
                        maxLength={8000}
                                onChange={(event) => setDraft(event.target.value)}
                                onKeyDown={(event) => {
                                    if (event.key === "Enter" && !event.shiftKey && !event.nativeEvent.isComposing) {
                                        event.preventDefault();
                                        event.currentTarget.form?.requestSubmit();
                                    }
                                }}
                                placeholder="Write a message…"
                                rows={2}
                                value={draft}
                            />
                            <div className="message-composer-footer">
                                <span>Enter to send · Shift + Enter for a new line</span>
                                <button className="button button--primary" disabled={pending !== null || !draft.trim()} type="submit">
                                    <Send aria-hidden="true" size={15} />
                                    {pending === "send" ? "Sending…" : "Send message"}
                                </button>
                            </div>
                        </form>
                    </>
                ) : (
                    <div className="conversation-thread-empty">
                        <div className="empty-icon"><MessageSquareText aria-hidden="true" size={19} /></div>
                        <h2>No conversations yet</h2>
                        <p>Create a conversation to begin saving messages in your workspace.</p>
                    </div>
                )}
            </div>
        </section>
    );
}
