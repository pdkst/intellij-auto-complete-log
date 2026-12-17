package io.github.pdkst.autocompletelog;

import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.command.undo.UndoManager;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.editor.EditorFactory;
import com.intellij.openapi.editor.event.BulkAwareDocumentListener;
import com.intellij.openapi.editor.event.DocumentEvent;
import com.intellij.openapi.editor.event.EditorFactoryEvent;
import com.intellij.openapi.editor.event.EditorFactoryListener;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.project.ProjectLocator;
import com.intellij.openapi.project.ProjectManagerListener;
import com.intellij.openapi.util.TextRange;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiExpression;
import com.intellij.psi.PsiExpressionList;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiJavaFile;
import com.intellij.psi.PsiLiteralExpression;
import com.intellij.psi.PsiMethodCallExpression;
import com.intellij.psi.PsiReferenceExpression;
import com.intellij.psi.util.PsiTreeUtil;
import org.jetbrains.annotations.NotNull;

import java.util.Collections;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 监听日志字符串中占位符（var={}）的删除，自动同步删除对应的方法参数。
 *
 * <p>例如删除 {@code log.info("method=> var1={}", var1)} 字符串中的 {@code var1}
 * 时，自动移除后面的参数 {@code var1}，无需手动按快捷键。</p>
 *
 * <p>注册方式：实现 ProjectManagerListener（标准 message bus topic），
 * 在项目打开时通过 EditorFactory.addEditorFactoryListener 注册编辑器监听器。
 * 注意：EditorFactoryListener 本身不是 topic，无法通过 applicationListeners 直接注册。</p>
 */
public final class LogPlaceholderDeleteListener implements ProjectManagerListener {

    private static final Logger LOG = Logger.getInstance(LogPlaceholderDeleteListener.class);

    /** 匹配 name={} 形式的占位符 */
    private static final Pattern PLACEHOLDER = Pattern.compile("([\\p{javaJavaIdentifierStart}][\\p{javaJavaIdentifierPart}]*)=\\{\\}");

    private static final Set<String> LOG_METHODS = Set.of("debug", "info", "warn", "error", "trace", "fatal");

    /** 防止监听器内部修改文档时递归触发 */
    private final Set<Document> inProgress = Collections.newSetFromMap(new WeakHashMap<>());

    /** 记录变更前占位符名（纯文本解析） */
    private final Map<Document, Set<String>> beforeNames = new WeakHashMap<>();

    /** 每个项目已注册的监听器，随项目生命周期释放（项目关闭时自动解除注册） */
    private final Map<Project, ProjectRegistration> registrations = new ConcurrentHashMap<>();

    @SuppressWarnings("removal")
    @Override
    public void projectOpened(@NotNull Project project) {
        // EditorFactoryListener 不是 message bus topic，必须用 EditorFactory API 注册。
        // 以 project 作为 Disposable 父节点：项目关闭时监听器自动注销，避免全局监听器泄漏。
        registrations.computeIfAbsent(project, p -> {
            ProjectRegistration registration = new ProjectRegistration(p);
            LOG.debug("Registering editor factory listener for log placeholder auto-delete");
            EditorFactory.getInstance().addEditorFactoryListener(new EditorFactoryListener() {
                @Override
                public void editorCreated(@NotNull EditorFactoryEvent event) {
                    Editor editor = event.getEditor();
                    if (resolveProject(editor) != p) {
                        return;  // 其它项目的编辑器由各自注册的监听器处理
                    }
                    LOG.debug("editorCreated: registering document listener");
                    registration.registerDocumentListener(editor);
                }
            }, p);

            // 项目打开时编辑器可能已经创建，补注册当前已打开且属于该项目的编辑器
            for (Editor editor : EditorFactory.getInstance().getAllEditors()) {
                if (resolveProject(editor) == p) {
                    registration.registerDocumentListener(editor);
                }
            }
            return registration;
        });
    }

    @Override
    public void projectClosed(@NotNull Project project) {
        registrations.remove(project);
        beforeNames.clear();
    }

    /**
     * 单个项目的注册状态：以项目作为 Disposable 父节点注册文档监听，
     * 项目关闭时由平台统一释放，不会残留在应用级 Disposable 根节点上。
     */
    private final class ProjectRegistration {

        private final Project project;

        /** 已注册 document 监听的文档，避免重复注册 */
        private final Set<Document> registeredDocuments = Collections.newSetFromMap(new WeakHashMap<>());

        ProjectRegistration(Project project) {
            this.project = project;
        }

        /** 给指定 editor 的 Document 注册删除监听（每个 Document 只注册一次） */
        void registerDocumentListener(Editor editor) {
            Document document = editor.getDocument();
            if (!registeredDocuments.add(document)) {
                return;  // 已注册过，避免同一 Document 多个 editor 视图重复注册
            }
            EditorFactory.getInstance().getEventMulticaster().addDocumentListener(
                    new BulkAwareDocumentListener.Simple() {
                        @Override
                        public void beforeDocumentChangeNonBulk(@NotNull DocumentEvent e) {
                            Project p = project;
                            if (p.isDisposed() || inProgress.contains(document)
                                    || UndoManager.getInstance(p).isUndoOrRedoInProgress()) {
                                return;
                            }
                            beforeNames.put(document, placeholderNamesAt(document, e.getOffset()));
                        }

                        @Override
                        public void documentChangedNonBulk(@NotNull DocumentEvent e) {
                            // 只处理删除（oldLength > 0）
                            if (e.getOldLength() <= 0 || e.getOldFragment().length() == 0) {
                                beforeNames.remove(document);
                                return;
                            }
                            Project p = project;
                            if (p.isDisposed() || inProgress.contains(document)
                                    || UndoManager.getInstance(p).isUndoOrRedoInProgress()) {
                                beforeNames.remove(document);
                                return;
                            }

                            Set<String> namesBefore = beforeNames.remove(document);
                            if (namesBefore == null || namesBefore.isEmpty()) {
                                return;
                            }

                            Set<String> namesAfter = placeholderNamesAt(document, e.getOffset());
                            namesBefore.removeAll(namesAfter);
                            if (namesBefore.isEmpty()) {
                                return;
                            }

                            Set<String> removedNames = namesBefore;
                            final int deletionOffset = e.getOffset();
                            LOG.debug("Placeholder deleted: " + removedNames + ", scheduling arg removal");
                            ApplicationManager.getApplication().invokeLater(() -> {
                                if (p.isDisposed() || !document.isWritable()) {
                                    return;
                                }
                                WriteCommandAction.writeCommandAction(p)
                                        .withName("Remove log argument")
                                        .run(() -> removeArguments(document, p, deletionOffset, removedNames));
                            }, o -> p.isDisposed());
                        }
                    },
                    project
            );
        }
    }

    /**
     * 获取 editor 所属项目。editor.getProject() 在 editorCreated 时可能为 null，
     * 此时通过文件→项目映射兜底。
     */
    private static Project resolveProject(Editor editor) {
        Project project = editor.getProject();
        if (project != null) {
            return project;
        }
        Document document = editor.getDocument();
        VirtualFile file = FileDocumentManager.getInstance().getFile(document);
        if (file == null) {
            return null;
        }
        return ProjectLocator.getInstance().guessProjectForFile(file);
    }

    /**
     * 从指定偏移所在（或紧邻）的字符串字面量中解析出占位符名集合（纯文本，不依赖 PSI）。
     * 先定位 offset 所在的引号对，再对引号内文本做正则匹配。
     */
    private static Set<String> placeholderNamesAt(Document document, int offset) {
        Set<String> result = new HashSet<>();
        CharSequence text = document.getCharsSequence();
        int length = document.getTextLength();
        if (length == 0) {
            return result;
        }

        int pos = Math.max(0, Math.min(offset, length - 1));
        // 向前找最近的未转义双引号
        int left = -1;
        for (int i = pos; i >= 0; i--) {
            if (text.charAt(i) == '"' && (i == 0 || text.charAt(i - 1) != '\\')) {
                left = i;
                break;
            }
        }
        if (left < 0) {
            return result;
        }
        // 向后找配对的未转义双引号
        int right = -1;
        for (int i = left + 1; i < length; i++) {
            if (text.charAt(i) == '"' && text.charAt(i - 1) != '\\') {
                right = i;
                break;
            }
        }
        if (right <= left) {
            return result;
        }

        String literal = text.subSequence(left, right + 1).toString();
        Matcher matcher = PLACEHOLDER.matcher(literal);
        while (matcher.find()) {
            result.add(matcher.group(1));
        }
        return result;
    }

    /**
     * 判断字面量是否是日志方法调用的第一个 String 参数。
     */
    private static boolean isLogFirstStringArgument(PsiLiteralExpression literal) {
        PsiMethodCallExpression call = PsiTreeUtil.getParentOfType(literal, PsiMethodCallExpression.class);
        if (call == null) {
            return false;
        }
        PsiReferenceExpression methodExpression = call.getMethodExpression();
        if (!LOG_METHODS.contains(methodExpression.getReferenceName())) {
            return false;
        }
        PsiExpressionList argumentList = call.getArgumentList();
        PsiExpression[] expressions = argumentList.getExpressions();
        if (expressions.length == 0 || !PsiTreeUtil.isAncestor(expressions[0], literal, false)) {
            return false;
        }
        return expressions[0].getType() != null
                && "java.lang.String".equals(expressions[0].getType().getCanonicalText());
    }

    /**
     * 删除参数列表中名字在 removedNames 中的参数（从后往前删，偏移量稳定），
     * 并吞掉参数前多余的逗号和空白。执行前用 PSI 校验字符串确实是日志调用的第一个参数。
     */
    private void removeArguments(Document document, Project project, int offset, Set<String> removedNames) {
        if (!inProgress.add(document)) {
            return;
        }
        try {
            PsiDocumentManager documentManager = PsiDocumentManager.getInstance(project);
            documentManager.doPostponedOperationsAndUnblockDocument(document);
            documentManager.commitDocument(document);

            PsiFile file = documentManager.getPsiFile(document);
            if (!(file instanceof PsiJavaFile)) {
                return;
            }

            int safeOffset = Math.max(0, Math.min(offset, document.getTextLength() - 1));
            PsiElement at = file.findElementAt(safeOffset);
            if (at == null) {
                at = file.findElementAt(Math.max(0, safeOffset - 1));
            }
            if (at == null) {
                return;
            }

            PsiLiteralExpression literal = PsiTreeUtil.getParentOfType(at, PsiLiteralExpression.class);
            if (literal == null || !isLogFirstStringArgument(literal)) {
                return;
            }
            PsiMethodCallExpression call = PsiTreeUtil.getParentOfType(literal, PsiMethodCallExpression.class);
            if (call == null) {
                return;
            }

            PsiExpression[] expressions = call.getArgumentList().getExpressions();
            for (int i = expressions.length - 1; i >= 1; i--) {
                PsiExpression expression = expressions[i];
                if (!removedNames.contains(expression.getText())) {
                    continue;
                }
                TextRange range = expression.getTextRange();
                int end = range.getEndOffset();
                int start = range.getStartOffset();

                // 吞掉前面的 ", "
                CharSequence text = document.getCharsSequence();
                while (start > 0 && Character.isWhitespace(text.charAt(start - 1))) {
                    start--;
                }
                if (start > 0 && text.charAt(start - 1) == ',') {
                    start--;
                    while (start > 0 && Character.isWhitespace(text.charAt(start - 1))) {
                        start--;
                    }
                }
                document.deleteString(start, end);
            }
            documentManager.commitDocument(document);
        } finally {
            inProgress.remove(document);
        }
    }
}
