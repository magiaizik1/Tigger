package View;

import Model.BonusContracts.QuestionDto;
import Model.LearningContracts.SourceRef;
import Model.LearningContracts.TutorReply;
import Model.LearningContracts.TutorRequest;
import Model.TextValidation;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.*;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.BiConsumer;

/** Presents a conversation about a confirmed answer; the controller provides all replies. */
public final class TutorPanel extends JPanel {
    private static final int MAX_MESSAGE_LENGTH = 500;
    private final JTextArea transcript = new JTextArea(12, 30);
    private final JTextField prompt = new JTextField(18);
    private final JButton send = new JButton("Send");
    private final JButton retry = new JButton("Retry");
    private final JButton close = new JButton("Close");
    private final JTextArea status = new JTextArea(" ");
    private final JProgressBar progress = new JProgressBar();
    private UUID conversationId;
    private UUID eventId;
    private Consumer<TutorRequest> askAction;
    private BiConsumer<UUID,TutorRequest> requestAction;
    private UUID pendingRequestId;
    private Runnable closeAction;
    private boolean busy;
    private String pendingMessage;
    private String retryMessage;

    public TutorPanel() {
        super(new BorderLayout(8, 8));
        setBackground(UiTheme.PAPER);
        setBorder(NavigationButtonStyle.cardBorder(14));
        getAccessibleContext().setAccessibleName("Study tutor");

        JLabel title = new JLabel("Ask Tutor");
        title.setForeground(UiTheme.GOLD_INK);
        title.setFont(title.getFont().deriveFont(Font.BOLD, 20f));
        add(title, BorderLayout.NORTH);

        transcript.setName("tutorTranscript");
        transcript.setEditable(false);
        transcript.setLineWrap(true);
        transcript.setWrapStyleWord(true);
        transcript.setBackground(UiTheme.CREAM);
        transcript.setForeground(UiTheme.PLUM);
        transcript.setCaretColor(UiTheme.PLUM);
        transcript.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
        transcript.getAccessibleContext().setAccessibleName("Question and tutor conversation");
        JScrollPane scroll = new JScrollPane(transcript);
        scroll.setBorder(BorderFactory.createLineBorder(UiTheme.LIGHT_BORDER, 1, true));
        scroll.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        add(scroll, BorderLayout.CENTER);

        JPanel bottom = new JPanel(new BorderLayout(4, 6));
        bottom.setOpaque(false);
        JLabel messageLabel = new JLabel("Your question");
        messageLabel.setForeground(UiTheme.PLUM);
        messageLabel.setLabelFor(prompt);
        prompt.setName("tutorPrompt");
        prompt.getAccessibleContext().setAccessibleName("Your question to the tutor");
        prompt.setToolTipText("Enter a follow-up question (up to 500 characters).");
        JPanel input = new JPanel(new BorderLayout(4, 3));
        input.setOpaque(false);
        input.add(messageLabel, BorderLayout.NORTH);
        input.add(prompt, BorderLayout.CENTER);
        input.add(send, BorderLayout.EAST);
        send.setName("tutorSend");
        retry.setName("tutorRetry");
        close.setName("tutorClose");
        NavigationButtonStyle.primary(send);
        NavigationButtonStyle.online(retry);
        NavigationButtonStyle.shell(close);
        NavigationButtonStyle.field(prompt);
        send.addActionListener(event -> submit(prompt.getText(), false));
        prompt.addActionListener(event -> submit(prompt.getText(), false));
        retry.addActionListener(event -> {
            if (retryMessage != null) submit(retryMessage, true);
        });
        close.addActionListener(event -> {
            reset();
            if (closeAction != null) closeAction.run();
        });
        prompt.getDocument().addDocumentListener(new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent event) { refreshControls(); }
            @Override public void removeUpdate(DocumentEvent event) { refreshControls(); }
            @Override public void changedUpdate(DocumentEvent event) { refreshControls(); }
        });

        status.setName("tutorStatus");
        status.setForeground(UiTheme.PLUM);
        status.setEditable(false);
        status.setFocusable(false);
        status.setOpaque(false);
        status.setLineWrap(true);
        status.setWrapStyleWord(true);
        status.setRows(3);
        status.getAccessibleContext().setAccessibleName("Tutor status");
        progress.setForeground(UiTheme.ROYAL_BLUE);
        progress.setName("tutorProgress");
        progress.getAccessibleContext().setAccessibleName("Waiting for tutor reply");
        JPanel feedback = new JPanel(new BorderLayout(4, 4));
        feedback.setOpaque(false);
        feedback.add(status, BorderLayout.CENTER);
        feedback.add(progress, BorderLayout.SOUTH);

        JPanel actions = new JPanel(new GridLayout(0, 1, 4, 4));
        actions.setOpaque(false);
        actions.add(retry);
        actions.add(close);
        bottom.add(input, BorderLayout.NORTH);
        bottom.add(feedback, BorderLayout.CENTER);
        bottom.add(actions, BorderLayout.SOUTH);
        add(bottom, BorderLayout.SOUTH);
        refreshControls();
    }

    public void setCloseAction(Runnable action) {
        closeAction = action;
    }

    public void setAskAction(Consumer<TutorRequest> action) {
        askAction = action;
        requestAction = null;
        refreshControls();
    }

    /** Async controllers must echo the per-request ID on all callbacks. */
    public void setRequestAction(BiConsumer<UUID,TutorRequest> action) {
        requestAction = Objects.requireNonNull(action);
        askAction = null;
        refreshControls();
    }

    public void setBusy(UUID requestId, boolean value) {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() -> setBusy(requestId, value));
            return;
        }
        if (requestId != null && requestId.equals(pendingRequestId)) updateBusy(value);
    }

    /** Call only after the controller has verified the ANSWERED event or practice attempt. */
    public void open(UUID eventId, QuestionDto question) {
        Objects.requireNonNull(eventId, "Answered event ID is required.");
        Objects.requireNonNull(question, "Question is required.");
        reset();
        this.eventId = eventId;
        conversationId = UUID.randomUUID();
        transcript.setText("Answered question:\n" + question.text() + "\n");
        for (int i = 0; i < question.options().size(); i++) {
            transcript.append((i + 1) + ". " + question.options().get(i) + "\n");
        }
        transcript.append("\nAsk about the question or the related course material.\n"
                + "If AI is enabled, your question and recent conversation are sent to Groq. "
                + "Do not include personal information.\n");
        transcript.setCaretPosition(0);
        refreshControls();
        prompt.requestFocusInWindow();
    }

    public void setBusy(boolean busy) {
        if (requestAction != null) return;
        updateBusy(busy);
    }

    private void updateBusy(boolean busy) {
        this.busy = conversationId != null && busy;
        refreshControls();
    }

    private void submit(String text, boolean retrying) {
        if (conversationId == null || busy || pendingMessage != null || (askAction == null && requestAction == null)) return;
        String message = text.strip();
        if (!validMessage(message)) return;
        TutorRequest request = new TutorRequest(conversationId, eventId, message);
        pendingMessage = message;
        pendingRequestId = UUID.randomUUID();
        UUID requestId = pendingRequestId;
        retryMessage = null;
        transcript.append("\n" + (retrying ? "You (retry): " : "You: ") + message + "\n");
        prompt.setText("");
        status.setText("Waiting for tutor reply...");
        refreshControls();
        transcript.setCaretPosition(transcript.getDocument().getLength());
        try {
            // The controller must perform any service or network operation off the EDT.
            if (requestAction != null) requestAction.accept(requestId, request);
            else askAction.accept(request);
        } catch (RuntimeException failure) {
            showRequestError(requestId, "Could not request a tutor reply.");
        }
    }

    public void appendReply(TutorReply reply) {
        if (requestAction != null) return;
        appendReply(pendingRequestId, reply);
    }

    public void appendReply(UUID requestId, TutorReply reply) {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() -> appendReply(requestId, reply));
            return;
        }
        Objects.requireNonNull(reply);
        if (requestId == null || !requestId.equals(pendingRequestId)) return;
        if (!reply.conversationId().equals(conversationId) || pendingMessage == null) return;
        transcript.append("\nTutor: " + reply.answer() + "\n");
        if (!reply.grounded()) {
            transcript.append("This reply is not verified against course sources.\n");
        }
        if (!reply.sources().isEmpty()) {
            transcript.append("Sources:\n");
            for (SourceRef source : reply.sources()) {
                transcript.append("• " + source.fileName() + ", page " + source.page()
                        + " (" + source.heading() + ")\n");
            }
        }
        if (!reply.followUps().isEmpty()) {
            transcript.append("Suggested follow-up questions:\n");
            for (String followUp : reply.followUps()) transcript.append("• " + followUp + "\n");
        }
        pendingMessage = null;
        pendingRequestId = null;
        retryMessage = null;
        busy = false;
        status.setText("Reply received.");
        transcript.setCaretPosition(transcript.getDocument().getLength());
        refreshControls();
    }

    /** For a controller that has already checked that the error belongs to the active request. */
    public void showError(String message) {
        if (conversationId != null) showError(conversationId, message);
    }

    /** Allows an asynchronous controller to discard failures from a closed conversation. */
    public void showError(UUID replyConversationId, String message) {
        if (requestAction != null || !Objects.equals(conversationId, replyConversationId)) return;
        showRequestError(pendingRequestId, message);
    }

    public void showRequestError(UUID requestId, String message) {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() -> showRequestError(requestId, message));
            return;
        }
        if (requestId == null || !requestId.equals(pendingRequestId) || pendingMessage == null) return;
        retryMessage = pendingMessage;
        pendingMessage = null;
        pendingRequestId = null;
        busy = false;
        transcript.append("\nTutor error: " + (TextValidation.hasVisibleContent(message)
                ? message : "Could not receive a tutor reply.") + "\n");
        transcript.setCaretPosition(transcript.getDocument().getLength());
        status.setText("Request failed. Retry or ask another question.");
        refreshControls();
    }

    /** Clears conversation data and invalidates late replies without removing integration callbacks. */
    public void reset() {
        conversationId = null;
        eventId = null;
        pendingRequestId = null;
        busy = false;
        pendingMessage = null;
        retryMessage = null;
        transcript.setText("");
        prompt.setText("");
        status.setText(" ");
        refreshControls();
    }

    private static boolean validMessage(String message) {
        return message.length() <= MAX_MESSAGE_LENGTH && TextValidation.hasVisibleContent(message);
    }

    private void refreshControls() {
        boolean active = conversationId != null;
        boolean waiting = active && (busy || pendingMessage != null);
        boolean canAsk = active && !waiting && (askAction != null || requestAction != null);
        if (canAsk && prompt.getText().strip().length() > MAX_MESSAGE_LENGTH) status.setText("Maximum 500 characters.");
        else if ("Maximum 500 characters.".equals(status.getText())) status.setText(" ");
        prompt.setEnabled(canAsk);
        send.setEnabled(canAsk && validMessage(prompt.getText().strip()));
        retry.setEnabled(canAsk && retryMessage != null);
        retry.setVisible(retryMessage != null);
        close.setEnabled(active);
        progress.setIndeterminate(waiting);
        progress.setVisible(waiting);
    }
}
