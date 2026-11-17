package com.ticketbooking.catalogue;

/** A Show's price for each seat category, in whole VND. */
public record CategoryPrices(long standard, long premium) {

    public CategoryPrices {
        if (standard <= 0 || premium <= 0) {
            throw new IllegalArgumentException("Prices must be greater than zero");
        }
    }

    public long of(SeatCategory category) {
        return switch (category) {
            case STANDARD -> standard;
            case PREMIUM -> premium;
        };
    }
}
