package com.boarshead.live.server.data;

import org.springframework.stereotype.Repository;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

@Repository
public class StationRecords {

    public record Stored(String kind, String id, String station, String up, String receivedAt, String json) {
    }

    private final Db db;

    public StationRecords(Db db) {
        this.db = db;
        db.write(c -> {
            try (Statement s = c.createStatement()) {
                s.execute("CREATE TABLE IF NOT EXISTS station_records(kind VARCHAR NOT NULL, id VARCHAR NOT NULL,"
                        + " station VARCHAR NOT NULL, up VARCHAR, received_at VARCHAR NOT NULL, json VARCHAR NOT NULL,"
                        + " PRIMARY KEY(kind, id))");
            }
            return null;
        });
    }

    // A station resends a record until it hears back, so a record already stored is left as it is.
    public void store(String kind, String id, String station, String up, String json) {
        db.write(c -> {
            try (PreparedStatement s = c.prepareStatement(
                    "INSERT INTO station_records(kind, id, station, up, received_at, json) SELECT ?, ?, ?, ?, ?, ?"
                            + " WHERE NOT EXISTS (SELECT 1 FROM station_records WHERE kind = ? AND id = ?)")) {
                s.setString(1, kind);
                s.setString(2, id);
                s.setString(3, station);
                s.setString(4, up);
                s.setString(5, Instant.now().toString());
                s.setString(6, json);
                s.setString(7, kind);
                s.setString(8, id);
                s.executeUpdate();
            }
            return null;
        });
    }

    public List<Stored> list(String kind) {
        return db.read(c -> {
            List<Stored> out = new ArrayList<>();
            try (PreparedStatement s = c.prepareStatement("SELECT kind, id, station, up, received_at, json"
                    + " FROM station_records WHERE kind = ? ORDER BY received_at DESC")) {
                s.setString(1, kind);
                try (ResultSet rs = s.executeQuery()) {
                    while (rs.next()) {
                        out.add(new Stored(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                                rs.getString(5), rs.getString(6)));
                    }
                }
            }
            return out;
        });
    }

    public Optional<Stored> find(String kind, String id) {
        return list(kind).stream().filter(r -> r.id().equals(id)).findFirst();
    }
}
