package io.phasetwo.service.model.jpa.migration;

import io.phasetwo.service.util.Domains;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import liquibase.change.custom.CustomTaskChange;
import liquibase.database.Database;
import liquibase.database.jvm.JdbcConnection;
import liquibase.exception.CustomChangeException;
import liquibase.exception.ValidationErrors;
import liquibase.resource.ResourceAccessor;
import org.jboss.logging.Logger;

public class NormalizeOrganizationDomains implements CustomTaskChange {

  private static final Logger log = Logger.getLogger(NormalizeOrganizationDomains.class);
  private static final int BATCH_SIZE = 500;

  @Override
  public void execute(Database database) throws CustomChangeException {
    if (!(database.getConnection() instanceof JdbcConnection jdbc)) {
      throw new CustomChangeException("A JDBC connection is required to normalize domains");
    }

    String schema = database.getDefaultSchemaName();
    String table = database.escapeTableName(null, schema, "ORGANIZATION_DOMAIN");
    String id = database.escapeColumnName(null, schema, "ORGANIZATION_DOMAIN", "ID");
    String domain = database.escapeColumnName(null, schema, "ORGANIZATION_DOMAIN", "DOMAIN");
    String normalized =
        database.escapeColumnName(null, schema, "ORGANIZATION_DOMAIN", "NORMALIZED_DOMAIN");
    String select =
        "SELECT " + id + ", " + domain + " FROM " + table + " WHERE " + normalized + " IS NULL";
    String update =
        "UPDATE "
            + table
            + " SET "
            + normalized
            + " = ? WHERE "
            + id
            + " = ? AND "
            + normalized
            + " IS NULL";
    String lastId = null;
    int invalid = 0;
    try (PreparedStatement write = jdbc.getUnderlyingConnection().prepareStatement(update)) {
      while (true) {
        List<String[]> rows = new ArrayList<>();
        String page = select + (lastId == null ? "" : " AND " + id + " > ?") + " ORDER BY " + id;
        try (PreparedStatement read = jdbc.getUnderlyingConnection().prepareStatement(page)) {
          read.setMaxRows(BATCH_SIZE);
          if (lastId != null) {
            read.setString(1, lastId);
          }
          try (ResultSet result = read.executeQuery()) {
            while (result.next()) {
              rows.add(new String[] {result.getString(1), result.getString(2)});
            }
          }
        }
        if (rows.isEmpty()) {
          break;
        }
        for (String[] row : rows) {
          var value = Domains.normalize(row[1]);
          if (value.isEmpty()) {
            invalid++;
          }
          write.setString(1, value.orElse(""));
          write.setString(2, row[0]);
          write.addBatch();
          lastId = row[0];
        }
        write.executeBatch();
      }
    } catch (SQLException e) {
      throw new CustomChangeException("Failed to backfill normalized organization domains", e);
    }
    if (invalid > 0) {
      log.warnf("%d existing organization domains could not be normalized", invalid);
    }
  }

  @Override
  public String getConfirmationMessage() {
    return "Normalized organization domain lookup values";
  }

  @Override
  public void setUp() {}

  @Override
  public void setFileOpener(ResourceAccessor resourceAccessor) {}

  @Override
  public ValidationErrors validate(Database database) {
    return new ValidationErrors();
  }
}
