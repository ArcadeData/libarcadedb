// SPDX-License-Identifier: Apache-2.0
package com.arcadedb.nativelib;

import com.arcadedb.ContextConfiguration;
import com.arcadedb.GlobalConfiguration;
import com.arcadedb.database.DocumentValidator;
import com.arcadedb.database.LocalDatabase;
import com.arcadedb.exception.DatabaseOperationException;
import com.arcadedb.exception.InvalidArgumentException;
import com.arcadedb.utility.DateUtils;
import com.arcadedb.utility.SystemVariableResolver;

import java.io.IOException;
import java.util.EnumMap;
import java.util.Map;

/**
 * Engine settings given when a database is opened, checked before the open so that an invalid one leaves no trace. They
 * have the effect of an {@code ALTER DATABASE} per setting, and are saved in the same place.
 */
final class DatabaseSettings {
  /** In the type each setting declares. */
  private final Map<GlobalConfiguration, Object> values = new EnumMap<>(GlobalConfiguration.class);

  /** @throws ArgumentException for an unknown key, a setting that is not database-scoped, or a value it does not accept */
  DatabaseSettings(final Map<String, Object> settings, final String databasePath, final boolean readOnly) {
    for (final Map.Entry<String, Object> e : settings.entrySet()) {
      final String key = e.getKey();
      final GlobalConfiguration setting = GlobalConfiguration.findByKey(key);
      if (setting == null)
        throw new ArgumentException("unknown setting: " + key);
      if (setting.getScope() != GlobalConfiguration.SCOPE.DATABASE)
        throw new ArgumentException("setting " + key + " has " + setting.getScope() + " scope and cannot be set for one database");
      if (readOnly && isFormat(setting))
        throw new ArgumentException("setting " + key + " is part of the schema and cannot be set on a read-only open");
      values.put(setting, check(setting, key, e.getValue(), databasePath));
    }
  }

  private static Object check(final GlobalConfiguration setting, final String key, final Object value, final String databasePath) {
    if (!(value instanceof Boolean || value instanceof Number || value instanceof String))
      throw new ArgumentException("setting " + key + " takes a boolean, a number or a string");
    try {
      final Object typed = setting.coerceFromAdminCommand(value);
      if (isFormat(setting))
        DateUtils.getFormatter((String) typed);
      if (setting.isStorageDirectory())
        setting.checkDatabaseStorageDirectory(SystemVariableResolver.INSTANCE.resolveSystemVariables((String) typed, ""), databasePath);
      return typed;
    } catch (final IllegalArgumentException | SecurityException e) {
      throw new ArgumentException("invalid value for setting " + key + ": " + e.getMessage());
    }
  }

  /** The two settings the engine keeps in the schema and not in the database configuration. */
  private static boolean isFormat(final GlobalConfiguration setting) {
    return setting == GlobalConfiguration.DATE_FORMAT || setting == GlobalConfiguration.DATE_TIME_FORMAT;
  }

  /** Puts the settings in the configuration a new database starts with: its creation uses them and saves them. */
  void applyTo(final ContextConfiguration configuration) {
    values.forEach((setting, value) -> {
      if (!isFormat(setting))
        configuration.setValue(setting, GlobalConfiguration.externalizeValue(value));
    });
  }

  /** Sets the date formats of an open database, which its schema saves. */
  void applyFormats(final LocalDatabase database) {
    // each setter saves the schema on its own: a datetime format the second one would refuse must fail before the first
    if (values.get(GlobalConfiguration.DATE_FORMAT) instanceof String dateFormat
        && values.get(GlobalConfiguration.DATE_TIME_FORMAT) instanceof String dateTimeFormat
        && !dateTimeFormat.equals(database.getSchema().getDateTimeFormat()))
      DocumentValidator.requireDateConstraintsSatisfiableUnder(database, "the datetime format to '" + dateTimeFormat + "'",
          database.getSerializer().getDateImplementation(), database.getSerializer().getDateTimeImplementation(),
          dateTimeFormat, dateFormat);
    if (values.get(GlobalConfiguration.DATE_FORMAT) instanceof String format)
      database.getSchema().setDateFormat(format);
    if (values.get(GlobalConfiguration.DATE_TIME_FORMAT) instanceof String format)
      database.getSchema().setDateTimeFormat(format);
  }

  /** Changes the settings of an existing database that was just opened and, unless it is read-only, saves them. */
  void applyTo(final LocalDatabase database, final boolean readOnly) {
    if (values.isEmpty())
      return;
    try {
      values.forEach((setting, value) -> {
        if (isFormat(setting))
          return;
        if (value instanceof Class<?> implementation)
          DocumentValidator.requireDateImplementationChangeSatisfiable(database, setting, implementation,
              setting.getKey() + " to " + implementation.getName());
        database.changeSetting(setting.getKey(),
            () -> database.getConfiguration().setValue(setting, GlobalConfiguration.externalizeValue(value)));
      });
      applyFormats(database);
      if (!readOnly)
        database.saveConfiguration();
    } catch (final IllegalArgumentException | InvalidArgumentException e) {
      // the value is valid, but not with the schema of this database
      throw new ArgumentException(e.getMessage());
    } catch (final IOException e) {
      throw new DatabaseOperationException("cannot save the settings of database " + database.getDatabasePath(), e);
    }
  }
}
