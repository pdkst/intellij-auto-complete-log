package io.github.pdkst.autocompletelog;

import com.intellij.openapi.Disposable;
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
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.TextRange;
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
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 监听日志字符串中占位符（var={}）的删除，自动同步删除对应的方法参数。
 *
 * <p>例如删除 {@code log.info("method=> var1={}", var1)} 字符串中的 {@code var1}
 * 时，自动移除后面的参数 {@code var1}，无需手动按快捷键。</p>
 *
 * <p>实现要点：</p>
 * <ul>
 *   <li>通过 EditorFactoryListener 给每个文档的 Document 注册监听器；</li>
 *   <li>在 beforeDocumentChange/documentChanged 中对占位符名做纯文本快照对比，
 *       找出被删掉的名字（纯文本避免监听器内 PSI 尚未提交的时序问题）；</li>
 *   <li>实际文档修改放到 invokeLater + WriteCommandAction 中执行，
 *       避免监听器内改文档（IDEA 不允许）并保证撤销/重做正确；</li>
 *   <li>修改前用 PSI 校验该字符串确实是日志调用的第一个参数；</li>
 *   <li>用 inProgress 集合防止自身修改再次触发监听。</li>
 * </ul>
 */
public final class LogPlaceholderDeleteListener implements EditorFactoryListener, Disposable {

    /** 匹配 name={} 形式的占位符 */
    private static final Pattern PLACEHOLDER = Pattern.compile("([\\p{javaJavaIdentifierStart}][\\p{javaJavaIdentifierPart}]*)=\\{\\}");

    private static final Set<String> LOG_METHODS = Set.of("debug", "info", "warn", "error", "trace", "fatal");

    /** 防止监听器内部修改文档时递归触发 */
    private final Set<Document> inProgress = Collections.newSetFromMap(new WeakHashMap<>());

    /** 记录变更前占位符名（纯文本解析） */
    private final Map<Document, Set<String>> beforeNames = new WeakHashMap<>();

    @Override
    public void editorCreated(@NotNull EditorFactoryEvent event) {
        Editor editor = event.getEditor();
        if (editor.getProject() == null) {
            return;
        }
        Document document = editor.getDocument();
        EditorFactory.getInstance().getEventMulticaster().addDocumentListener(
                new BulkAwareDocumentListener.Simple() {
                    @Override
                    public void beforeDocumentChangeNonBulk(@NotNull DocumentEvent e) {
                        if (inProgress.contains(document)) {
                            return;
                        }
                        Project project = editor.getProject();
                        if (project == null || project.isDisposed()
                                || UndoManager.getInstance(project).isUndoOrRedoInProgress()) {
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
                        if (inProgress.contains(document)) {
                            beforeNames.remove(document);
                            return;
                        }
                        Project project = editor.getProject();
                        if (project == null || project.isDisposed()
                                || UndoManager.getInstance(project).isUndoOrRedoInProgress()) {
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
                        ApplicationManager.getApplication().invokeLater(() -> {
                            if (project.isDisposed() || !document.isWritable()) {
                                return;
                            }
                            WriteCommandAction.writeCommandAction(project)
                                    .withName("Remove log argument")
                                    .run(() -> removeArguments(document, project, deletionOffset, removedNames));
                        }, o -> project.isDisposed());
                    }
                },
                this  // 以本监听器作为 parent disposable，插件卸载/IDE 关闭时自动清理
        );
    }

    @Override
    public void editorReleased(@NotNull EditorFactoryEvent event) {
        // document listener 由 this(Disposable) 统一管理，无需单独移除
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

    @Override
    public void dispose() {
        inProgress.clear();
        beforeNames.clear();
    }
}
