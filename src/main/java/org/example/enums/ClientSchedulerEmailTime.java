package org.example.enums;

public enum ClientSchedulerEmailTime {

    ONE_WEEK(1, 7, "1 Week"),
    TWO_WEEKS(2, 14, "2 Weeks"),
    ONE_MONTH(3, 30, "1 Month");

    private final int id;
    private final int days;
    private final String label;

    ClientSchedulerEmailTime(int id, int days, String label) {
        this.id = id;
        this.days = days;
        this.label = label;
    }

    public int getId() {
        return id;
    }

    public int getDays() {
        return days;
    }

    public String getLabel() {
        return label;
    }

    public static ClientSchedulerEmailTime fromId(int id) {
        for (ClientSchedulerEmailTime value : values()) {
            if (value.id == id) {
                return value;
            }
        }
        throw new IllegalArgumentException("No schedule email time found for id: " + id);
    }
}
