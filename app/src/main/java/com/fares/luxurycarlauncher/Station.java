package com.fares.luxurycarlauncher;

/** One Jordanian radio station from assets/stations.json. */
public final class Station {
    public final String id;
    public final String name;
    public final String frequency;
    public final String genre;
    public final String url;

    public Station(String id, String name, String frequency, String genre, String url) {
        this.id = id;
        this.name = name;
        this.frequency = frequency;
        this.genre = genre;
        this.url = url;
    }

    public String metaLine() {
        if (genre == null || genre.isEmpty()) return frequency;
        return frequency + "  ·  " + genre;
    }
}
