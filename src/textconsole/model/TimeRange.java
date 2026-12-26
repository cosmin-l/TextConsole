package textconsole.model;

/** The time ranges offered by JConsole's "Time Range" combo boxes. */
public enum TimeRange {
    MIN_1("1 min", 60_000L),
    MIN_5("5 min", 5 * 60_000L),
    MIN_10("10 min", 10 * 60_000L),
    MIN_30("30 min", 30 * 60_000L),
    HOUR_1("1 hour", 3_600_000L),
    HOUR_2("2 hours", 2 * 3_600_000L),
    HOUR_3("3 hours", 3 * 3_600_000L),
    HOUR_6("6 hours", 6 * 3_600_000L),
    HOUR_12("12 hours", 12 * 3_600_000L),
    DAY_1("1 day", 86_400_000L),
    DAY_7("7 days", 7 * 86_400_000L),
    MONTH_1("1 month", 30 * 86_400_000L),
    MONTH_3("3 months", 91 * 86_400_000L),
    MONTH_6("6 months", 182 * 86_400_000L),
    YEAR_1("1 year", 365 * 86_400_000L),
    ALL("All", -1);

    private final String label;
    private final long millis;

    TimeRange(String label, long millis) {
        this.label = label;
        this.millis = millis;
    }

    /** Range length in milliseconds, or -1 for "All". */
    public long millis() {
        return millis;
    }

    @Override
    public String toString() {
        return label;
    }
}
