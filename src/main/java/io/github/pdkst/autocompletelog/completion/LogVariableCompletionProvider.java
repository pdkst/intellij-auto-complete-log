package io.github.pdkst.autocompletelog.completion;

import com.intellij.codeInsight.completion.CompletionParameters;
import com.intellij.codeInsight.completion.CompletionProvider;
import com.intellij.codeInsight.completion.CompletionResultSet;
import com.intellij.codeInsight.lookup.LookupElementBuilder;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.psi.*;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.util.ProcessingContext;
import io.github.pdkst.autocompletelog.util.VariableCollector;
import org.jetbrains.annotations.NotNull;

import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * 日志变量补全提供者
 * 实现位置判断和补全触发逻辑
 */
public class LogVariableCompletionProvider extends CompletionProvider<CompletionParameters> {

    // 日志方法名
    private static final Set<String> LOG_METHODS = Set.of("debug", "info", "warn", "error", "trace", "fatal");

    private static final Logger LOG = Logger.getInstance(LogVariableCompletionProvider.class);

    @Override
    protected void addCompletions(@NotNull CompletionParameters parameters,
                                  @NotNull ProcessingContext context,
                                  @NotNull CompletionResultSet result) {
        try {
            doAddCompletions(parameters, result);
        } catch (Exception e) {
            // 补全提供者抛异常会中断整个补全流程（弹窗直接不出现），这里兜底只记录日志
            LOG.warn("Failed to collect log variables for completion", e);
        }
    }

    private void doAddCompletions(@NotNull CompletionParameters parameters,
                                  @NotNull CompletionResultSet result) {
        PsiElement position = parameters.getPosition();
        
        // 1. 检查是否在字符串字面量中
        PsiLiteralExpression literalExpression = PsiTreeUtil.getParentOfType(position, PsiLiteralExpression.class);
        if (literalExpression == null) {
            return;
        }
        
        // 2. 检查是否在日志方法调用的字符串参数中
        PsiMethodCallExpression methodCall = findLogMethodCall(literalExpression);
        if (methodCall == null) {
            return;
        }
        
        // 3. 验证字符串是日志方法的第一个参数
        if (!isFirstStringParameter(methodCall, literalExpression)) {
            return;
        }
        
        // 4. 获取当前输入的前缀（变量名部分）
        String prefix = extractVariablePrefix(parameters, literalExpression);
        if (prefix == null) {
            return;
        }
        
        // 5. 收集可用的变量
        List<PsiVariable> variables = VariableCollector.collectAvailableVariables(position);
        
        // 6. 使用带前缀的结果集进行过滤
        CompletionResultSet filteredResult = result.withPrefixMatcher(prefix);
        
        // 7. 添加补全建议
        for (PsiVariable variable : variables) {
            String varName = variable.getName();
            if (varName != null) {
                LookupElementBuilder element = LookupElementBuilder.create(varName)
                        .withTypeText(variable.getType().getPresentableText(), true)
                        .withIcon(variable.getIcon(0))
                        .withInsertHandler(new LogParameterInsertHandler(variable));
                filteredResult.addElement(element);
            }
        }
    }
    
    /**
     * 查找包含当前位置的日志方法调用
     */
    private PsiMethodCallExpression findLogMethodCall(PsiElement element) {
        PsiMethodCallExpression methodCall = PsiTreeUtil.getParentOfType(element, PsiMethodCallExpression.class);
        if (methodCall == null) {
            return null;
        }
        
        PsiReferenceExpression methodExpression = methodCall.getMethodExpression();
        String methodName = methodExpression.getReferenceName();
        
        if (!LOG_METHODS.contains(methodName)) {
            return null;
        }
        
        return methodCall;
    }
    
    /**
     * 检查字面量是否是日志方法的第一个字符串参数
     */
    private boolean isFirstStringParameter(PsiMethodCallExpression methodCall, PsiLiteralExpression literal) {
        PsiExpressionList argumentList = methodCall.getArgumentList();
        PsiExpression[] expressions = argumentList.getExpressions();
        
        if (expressions.length == 0) {
            return false;
        }
        
        PsiExpression firstArg = expressions[0];
        if (!PsiTreeUtil.isAncestor(firstArg, literal, false)) {
            return false;
        }

        PsiType firstArgType = firstArg.getType();
        return firstArgType != null &&
               Objects.equals(firstArgType.getCanonicalText(), "java.lang.String");
    }
    
    /**
     * 提取当前位置的变量名前缀。
     *
     * <p>注意：补全时 {@code parameters.getPosition()} 来自一份在光标处插入了
     * {@code IntelliJRulezzz} 占位符的 PSI 副本，其偏移量比真实编辑器文档更大，
     * 因此只能基于副本自身的文本（{@code literal.getText()}）和偏移量计算，
     * 绝不能拿副本的 range 去读 Editor 的 Document，否则会抛 IndexOutOfBoundsException
     * 并导致整个补全被中断（弹窗不出现）。</p>
     */
    private String extractVariablePrefix(CompletionParameters parameters, PsiLiteralExpression literal) {
        String literalText = literal.getText();
        int offsetInLiteral = parameters.getOffset() - literal.getTextRange().getStartOffset();

        // 下标 0 是左引号，因此有效内容从 1 开始
        if (offsetInLiteral < 1 || offsetInLiteral > literalText.length()) {
            return null;
        }

        // 从光标位置向前查找，确定变量名的开始位置（不越过左引号）
        int varStart = offsetInLiteral;
        while (varStart > 1 && isValidIdentifierChar(literalText.charAt(varStart - 1))) {
            varStart--;
        }

        // 空前缀时也允许触发补全
        return literalText.substring(varStart, offsetInLiteral);
    }
    
    private boolean isValidIdentifierChar(char c) {
        return Character.isLetterOrDigit(c) || c == '_';
    }
}
