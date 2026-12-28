package io.borrelguard.spring;

import io.borrelguard.limit.Quota;
import io.borrelguard.limit.Resource;
import io.borrelguard.usage.Unit;
import io.borrelguard.usage.Usage;
import java.lang.reflect.Method;
import java.math.BigInteger;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.core.DefaultParameterNameDiscoverer;
import org.springframework.core.ParameterNameDiscoverer;
import org.springframework.expression.ParseException;
import org.springframework.expression.spel.SpelNode;
import org.springframework.expression.spel.ast.CompoundExpression;
import org.springframework.expression.spel.ast.FunctionReference;
import org.springframework.expression.spel.ast.MethodReference;
import org.springframework.expression.spel.ast.PropertyOrFieldReference;
import org.springframework.expression.spel.ast.VariableReference;
import org.springframework.expression.spel.standard.SpelExpression;
import org.springframework.expression.spel.standard.SpelExpressionParser;
import org.springframework.expression.spel.support.StandardEvaluationContext;

final class BorrelLimitExpression {

    private static final SpelExpressionParser PARSER = new SpelExpressionParser();
    private static final ParameterNameDiscoverer NAMES = new DefaultParameterNameDiscoverer();

    private final Method method;
    private final String attribute;
    private final String outcome;
    private final Map<String, Integer> positions;
    private final SpelExpression expression;

    BorrelLimitExpression(Method method, String attribute, String text, String outcome) {
        this.method = method;
        this.attribute = attribute;
        this.outcome = outcome;
        this.positions = positionsByName(method);
        this.expression = parse(text);
        requireHashAtTheStart(expression.getAST());
        requireKnownVariables(expression.getAST());
    }

    Object evaluate(Object[] arguments, Object outcomeValue) {
        try {
            return expression.getValue(contextFor(arguments, outcomeValue));
        } catch (RuntimeException e) {
            throw failed(e);
        }
    }

    Usage evaluateUsage(Object[] arguments, Object outcomeValue, Resource resource) {
        Object value = evaluate(arguments, outcomeValue);
        try {
            return value instanceof Usage usage ? usage : Usage.of(wholeNumber(value), onlyUnitOf(resource));
        } catch (RuntimeException e) {
            throw failed(e);
        }
    }

    private static Map<String, Integer> positionsByName(Method method) {
        Map<String, Integer> positions = new LinkedHashMap<>();
        for (int i = 0; i < method.getParameterCount(); i++) {
            positions.put("p" + i, i);
            positions.put("a" + i, i);
        }
        String[] names = NAMES.getParameterNames(method);
        for (int i = 0; names != null && i < names.length; i++) {
            positions.put(names[i], i);
        }
        return positions;
    }

    private StandardEvaluationContext contextFor(Object[] arguments, Object outcomeValue) {
        StandardEvaluationContext context = new StandardEvaluationContext();
        positions.forEach((name, position) -> context.setVariable(name, arguments[position]));
        if (outcome != null) {
            context.setVariable(outcome, outcomeValue);
        }
        return context;
    }

    private SpelExpression parse(String text) {
        try {
            return PARSER.parseRaw(text);
        } catch (ParseException | IllegalArgumentException | IllegalStateException e) {
            throw BorrelLimitMethod.mistake(method,
                    "'" + attribute + "' is not a valid expression: \"" + text + "\". " + e.getMessage(), e);
        }
    }

    private void requireHashAtTheStart(SpelNode node) {
        SpelNode first = node;
        while (first instanceof CompoundExpression) {
            first = first.getChild(0);
        }
        if (first instanceof PropertyOrFieldReference || first instanceof MethodReference) {
            throw unknown(first.toStringAST(), "A variable starts with a '#'. ");
        }
    }

    private void requireKnownVariables(SpelNode node) {
        if (node instanceof VariableReference || node instanceof FunctionReference) {
            String name = node.toStringAST().substring(1);
            boolean known = name.equals("this") || name.equals(outcome) || positions.containsKey(name);
            if (!known) {
                throw unknown("#" + name, "");
            }
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            requireKnownVariables(node.getChild(i));
        }
    }

    private IllegalStateException unknown(String name, String hint) {
        Set<String> known = positions.keySet().stream().map(variable -> "#" + variable).collect(Collectors.toSet());
        if (outcome != null) {
            known.add("#" + outcome);
        }
        return BorrelLimitMethod.mistake(method, "'" + attribute + "' uses the unknown name '" + name + "'. " + hint
                + "Use one of these: " + known.stream().sorted().collect(Collectors.joining(", "))
                + ". If the name of a parameter is missing, compile with -parameters", null);
    }

    private static long wholeNumber(Object value) {
        if (value instanceof Long || value instanceof Integer || value instanceof Short || value instanceof Byte) {
            return ((Number) value).longValue();
        }
        if (value instanceof BigInteger large) {
            return large.longValueExact();
        }
        String type = value == null ? "null" : value.getClass().getName();
        throw new IllegalArgumentException("It must return a Usage or a whole number, but it returned " + type);
    }

    private static Unit onlyUnitOf(Resource resource) {
        List<String> units = resource.quotas().map(Quota::unit).distinct().toList();
        if (units.size() == 1) {
            return Unit.of(units.get(0));
        }
        String quotas = units.isEmpty() ? "no quota" : "quotas for " + String.join(" and ", units);
        throw new IllegalArgumentException("The resource '" + resource.name() + "' has " + quotas
                + ", so a number is not clear enough. Return a Usage instead");
    }

    private IllegalStateException failed(RuntimeException cause) {
        return new IllegalStateException("The expression '" + attribute + "' of @BorrelLimit on "
                + BorrelLimitMethod.nameOf(method) + " failed: \"" + expression.getExpressionString() + "\". "
                + cause.getMessage(), cause);
    }
}
