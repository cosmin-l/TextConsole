package textconsole.util;

import javax.management.ObjectName;
import javax.management.openmbean.CompositeData;
import javax.management.openmbean.TabularData;
import java.lang.reflect.Array;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Parses user input into JMX attribute / parameter values, and renders values as text. */
public final class Values {
    private Values() {}

    private static final Set<String> SCALARS = Set.of(
            "int", "java.lang.Integer", "long", "java.lang.Long", "short", "java.lang.Short",
            "byte", "java.lang.Byte", "float", "java.lang.Float", "double", "java.lang.Double",
            "boolean", "java.lang.Boolean", "char", "java.lang.Character", "java.lang.String",
            "java.math.BigInteger", "java.math.BigDecimal", "javax.management.ObjectName",
            "java.lang.Object");

    private static final Map<String, String> ARRAY_CODES = Map.of(
            "[I", "int", "[J", "long", "[S", "short", "[B", "byte", "[F", "float", "[D", "double",
            "[Z", "boolean", "[C", "char");

    /** True if a value of this JMX type name can be typed in by the user. */
    public static boolean isEditable(String type) {
        if (SCALARS.contains(type)) return true;
        String component = arrayComponent(type);
        return component != null && SCALARS.contains(component);
    }

    private static String arrayComponent(String type) {
        if (ARRAY_CODES.containsKey(type)) return ARRAY_CODES.get(type);
        if (type.startsWith("[L") && type.endsWith(";")) return type.substring(2, type.length() - 1);
        if (type.endsWith("[]")) return type.substring(0, type.length() - 2);
        return null;
    }

    public static boolean isNumeric(Object v) {
        return v instanceof Number;
    }

    public static boolean isPrimitive(String type) {
        return switch (type) {
            case "int", "long", "short", "byte", "float", "double", "boolean", "char" -> true;
            default -> false;
        };
    }

    /** Converts text to a value of the given JMX type name. */
    public static Object parse(String text, String type) {
        String comp = arrayComponent(type);
        if (comp != null) {
            String t = text.trim();
            if (t.startsWith("[") && t.endsWith("]")) t = t.substring(1, t.length() - 1);
            String[] parts = t.isEmpty() ? new String[0] : t.split("\\s*,\\s*");
            Class<?> cls = classFor(comp);
            Object arr = Array.newInstance(cls, parts.length);
            for (int i = 0; i < parts.length; i++) Array.set(arr, i, parseScalar(parts[i], comp));
            return arr;
        }
        return parseScalar(text, type);
    }

    private static Object parseScalar(String text, String type) {
        String t = type.equals("java.lang.String") || type.equals("char") || type.equals("java.lang.Character")
                ? text : text.trim();
        if (!isPrimitive(type) && !type.equals("java.lang.String") && (t.isEmpty() || t.equals("null"))) return null;
        try {
            return switch (type) {
                case "int", "java.lang.Integer" -> Integer.decode(t.replace("_", ""));
                case "long", "java.lang.Long" -> Long.decode(t.replace("_", ""));
                case "short", "java.lang.Short" -> Short.decode(t);
                case "byte", "java.lang.Byte" -> Byte.decode(t);
                case "float", "java.lang.Float" -> Float.parseFloat(t);
                case "double", "java.lang.Double" -> Double.parseDouble(t);
                case "boolean", "java.lang.Boolean" -> {
                    if (t.equalsIgnoreCase("true")) yield Boolean.TRUE;
                    if (t.equalsIgnoreCase("false")) yield Boolean.FALSE;
                    throw new IllegalArgumentException("expected true or false");
                }
                case "char", "java.lang.Character" -> {
                    if (t.length() != 1) throw new IllegalArgumentException("expected a single character");
                    yield t.charAt(0);
                }
                case "java.lang.String", "java.lang.Object" -> t;
                case "java.math.BigInteger" -> new BigInteger(t);
                case "java.math.BigDecimal" -> new BigDecimal(t);
                case "javax.management.ObjectName" -> new ObjectName(t);
                default -> throw new IllegalArgumentException("type " + type + " cannot be entered as text");
            };
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Invalid value '" + text + "' for type " + type
                    + (e.getMessage() != null ? ": " + e.getMessage() : ""), e);
        } catch (Exception e) {
            throw new IllegalArgumentException("Invalid value '" + text + "' for type " + type + ": " + e.getMessage(), e);
        }
    }

    private static Class<?> classFor(String type) {
        return switch (type) {
            case "int" -> int.class;
            case "long" -> long.class;
            case "short" -> short.class;
            case "byte" -> byte.class;
            case "float" -> float.class;
            case "double" -> double.class;
            case "boolean" -> boolean.class;
            case "char" -> char.class;
            case "java.lang.Integer" -> Integer.class;
            case "java.lang.Long" -> Long.class;
            case "java.lang.Short" -> Short.class;
            case "java.lang.Byte" -> Byte.class;
            case "java.lang.Float" -> Float.class;
            case "java.lang.Double" -> Double.class;
            case "java.lang.Boolean" -> Boolean.class;
            case "java.lang.Character" -> Character.class;
            case "java.math.BigInteger" -> BigInteger.class;
            case "java.math.BigDecimal" -> BigDecimal.class;
            case "javax.management.ObjectName" -> ObjectName.class;
            case "java.lang.String" -> String.class;
            default -> Object.class;
        };
    }

    /** Human readable short type name: "[Ljava.lang.String;" -> "String[]". */
    public static String prettyType(String type) {
        if (type == null) return "?";
        String comp = arrayComponent(type);
        if (comp != null) return prettyType(comp) + "[]";
        if (type.startsWith("java.lang.") && type.indexOf('.', 10) < 0) return type.substring(10);
        if (type.equals("javax.management.openmbean.CompositeData")) return "CompositeData";
        if (type.equals("javax.management.openmbean.TabularData")) return "TabularData";
        return type;
    }

    /** One-line summary of a value for table cells. */
    public static String summary(Object v) {
        if (v == null) return "null";
        if (v instanceof CompositeData cd) {
            return "CompositeData " + cd.getCompositeType().getTypeName() + " (Enter to view)";
        }
        if (v instanceof TabularData td) {
            return "TabularData [" + td.size() + " rows] (Enter to view)";
        }
        if (v.getClass().isArray()) {
            int n = Array.getLength(v);
            StringBuilder sb = new StringBuilder("[");
            for (int i = 0; i < n && sb.length() < 200; i++) {
                if (i > 0) sb.append(", ");
                sb.append(summary(Array.get(v, i)));
            }
            if (sb.length() >= 200) sb.append(", ...");
            return sb.append("]").toString();
        }
        String s = String.valueOf(v);
        return s.replace("\r", "").replace('\n', ' ');
    }

    /** Full multi-line rendering, expanding composite and tabular data like JConsole's value viewer. */
    public static String full(Object v) {
        StringBuilder sb = new StringBuilder();
        render(sb, v, 0);
        return sb.toString();
    }

    private static void indent(StringBuilder sb, int level) {
        sb.append("  ".repeat(level));
    }

    private static void render(StringBuilder sb, Object v, int level) {
        if (v instanceof CompositeData cd) {
            sb.append("CompositeData (").append(cd.getCompositeType().getTypeName()).append(")\n");
            for (String key : cd.getCompositeType().keySet()) {
                indent(sb, level + 1);
                sb.append(key).append(": ");
                render(sb, cd.get(key), level + 1);
            }
        } else if (v instanceof TabularData td) {
            sb.append("TabularData (").append(td.getTabularType().getTypeName()).append(", ")
                    .append(td.size()).append(" rows, index ").append(td.getTabularType().getIndexNames()).append(")\n");
            int i = 0;
            for (Object row : td.values()) {
                indent(sb, level + 1);
                if (row instanceof CompositeData rcd && isKeyValue(rcd)) {
                    sb.append(summary(rcd.get("key"))).append(" = ");
                    render(sb, rcd.get("value"), level + 1);
                } else {
                    sb.append('[').append(i).append("] ");
                    render(sb, row, level + 1);
                }
                i++;
            }
        } else if (v != null && v.getClass().isArray()) {
            int n = Array.getLength(v);
            boolean simple = n == 0 || !(Array.get(v, 0) instanceof CompositeData || Array.get(v, 0) instanceof TabularData);
            if (simple && n <= 8) {
                sb.append(summary(v)).append('\n');
            } else {
                sb.append(v.getClass().getComponentType().getSimpleName()).append('[').append(n).append("]\n");
                for (int i = 0; i < n; i++) {
                    indent(sb, level + 1);
                    sb.append('[').append(i).append("] ");
                    render(sb, Array.get(v, i), level + 1);
                }
            }
        } else if (v instanceof Collection<?> c) {
            sb.append(v.getClass().getSimpleName()).append(" [").append(c.size()).append("]\n");
            int i = 0;
            for (Object o : c) {
                indent(sb, level + 1);
                sb.append('[').append(i++).append("] ");
                render(sb, o, level + 1);
            }
        } else if (v instanceof Map<?, ?> m) {
            sb.append(v.getClass().getSimpleName()).append(" [").append(m.size()).append("]\n");
            for (var e : m.entrySet()) {
                indent(sb, level + 1);
                sb.append(e.getKey()).append(" = ");
                render(sb, e.getValue(), level + 1);
            }
        } else {
            String s = String.valueOf(v);
            if (s.indexOf('\n') >= 0) {
                sb.append('\n');
                for (String line : s.split("\n")) {
                    indent(sb, level + 1);
                    sb.append(line).append('\n');
                }
            } else {
                sb.append(s).append('\n');
            }
        }
    }

    private static boolean isKeyValue(CompositeData cd) {
        Set<String> keys = cd.getCompositeType().keySet();
        return keys.size() == 2 && keys.containsAll(List.of("key", "value"));
    }
}
