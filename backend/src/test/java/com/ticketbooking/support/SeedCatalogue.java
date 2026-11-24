package com.ticketbooking.support;

/**
 * Display names of the seeded catalogue (ADR 0001), for tests that look Shows up by Event and
 * Venue. Event 1 and Event 2 and Venues A and B keep the schedules, prices and layouts ADR 0001
 * agreed under these names.
 */
public final class SeedCatalogue {

    /** Event 1, a Concert. */
    public static final String EVENT_1 = "Hòa nhạc Mùa Thu";
    /** Event 2, Theatre. */
    public static final String EVENT_2 = "Kịch: Chuyến tàu đêm";
    /** The Sports Event: one Show at Venue B. */
    public static final String SPORTS = "Giải bóng bàn mở rộng";
    /** The Conference: one Show at each Venue. */
    public static final String CONFERENCE = "Hội nghị Lập trình viên";
    /** The Event of Genre Other: one Show at Venue A, seeded without an image. */
    public static final String OTHER = "Đêm hài độc thoại";
    /** The Draft Event: one Show at Venue B. */
    public static final String DRAFT = "Nhạc Jazz dưới trăng";

    /** Venue A: 5 rows of 8, in Hà Nội. */
    public static final String VENUE_A = "Sân khấu Tràng An";
    /** Venue B: 6 rows of 10, in TP.HCM. */
    public static final String VENUE_B = "Nhà hát Bến Nghé";

    public static final String HA_NOI = "Hà Nội";
    public static final String HO_CHI_MINH_CITY = "TP.HCM";

    private SeedCatalogue() {
    }
}
