package com.test.agent.core;

import java.math.BigDecimal;
import java.math.MathContext;

/** Exact arithmetic, so sums are never left to the model. */
public final class Calc {
    private String s;
    private int i;

    public static String answer(String text) {
        String e = text.toLowerCase().replaceAll("\\b(?:batao|kitna|kitne|hua|hoga|hai|total|calculate|what is)\\b|[=?]", "")
                .replace('×', '*').replace('÷', '/').replaceAll("(?<=\\d)\\s*x\\s*(?=\\d)", "*").replaceAll("\\s", "");
        if (!e.matches("[\\d.+*/()-]+") || !e.matches(".*\\d[+*/-]\\(?\\d.*")) return null;
        if (!e.matches(".*[+*].*") && e.equals(text.replaceAll("\\s", ""))) return null;
        try {
            Calc c = new Calc();
            c.s = e;
            BigDecimal v = c.sum();
            return c.i == e.length() ? e + " = " + v.stripTrailingZeros().toPlainString() : null;
        } catch (RuntimeException x) {
            return null;
        }
    }

    private boolean eat(char c) {
        if (i < s.length() && s.charAt(i) == c) {
            i++;
            return true;
        }
        return false;
    }

    private BigDecimal sum() {
        BigDecimal v = product();
        while (true) {
            if (eat('+')) v = v.add(product());
            else if (eat('-')) v = v.subtract(product());
            else return v;
        }
    }

    private BigDecimal product() {
        BigDecimal v = value();
        while (true) {
            if (eat('*')) v = v.multiply(value());
            else if (eat('/')) v = v.divide(value(), MathContext.DECIMAL64);
            else return v;
        }
    }

    private BigDecimal value() {
        if (eat('-')) return value().negate();
        if (eat('(')) {
            BigDecimal v = sum();
            eat(')');
            return v;
        }
        int start = i;
        while (i < s.length() && (Character.isDigit(s.charAt(i)) || s.charAt(i) == '.')) i++;
        return new BigDecimal(s.substring(start, i));
    }
}
