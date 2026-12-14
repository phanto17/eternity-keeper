/**
 * Eternity Keeper, a Pillars of Eternity save game editor.
 * Copyright (C) 2015 the authors.
 * <p>
 * Eternity Keeper is free software: you can redistribute it and/or
 * modify it under the terms of the GNU General Public License as
 * published by the Free Software Foundation, either version 3 of the
 * License, or (at your option) any later version.
 * <p>
 * Eternity Keeper is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <http://www.gnu.org/licenses/>.
 */

package uk.me.mantas.eternity;

import org.slf4j.LoggerFactory;

/**
 * Thin printf-style SLF4J facade preserving the editor's log format without
 * allocating a stack trace on every log call.
 */
public class Logger {
	private final String displayClassName;
	private final org.slf4j.Logger slfLogger;

	private Logger (final Class<?> cls) {
		final String padded = String.format("%-20s", cls.getSimpleName());
		this.displayClassName = padded.length() > 20 ? padded.substring(0, 20) : padded;
		this.slfLogger = LoggerFactory.getLogger(cls);
	}

	public void info (final String format, final Object... varargs) {
		if (slfLogger.isInfoEnabled()) {
			slfLogger.info(formatLine("INFO ", format, varargs));
		}
	}

	public void warn (final String format, final Object... varargs) {
		if (slfLogger.isWarnEnabled()) {
			slfLogger.warn(formatLine("WARN ", format, varargs));
		}
	}

	public void error (final String format, final Object... varargs) {
		if (slfLogger.isErrorEnabled()) {
			slfLogger.error(formatLine("ERROR", format, varargs));
		}
	}

	public void error (final Throwable t, final String format, final Object... varargs) {
		if (slfLogger.isErrorEnabled()) {
			slfLogger.error(formatLine("ERROR", format, varargs), t);
		}
	}

	private String formatLine (final String level, final String format, final Object... varargs) {
		final String message = String.format(format, varargs);
		final StringBuilder sb = new StringBuilder(displayClassName.length() + message.length() + 12);
		sb.append(displayClassName).append(' ').append(level).append("  ").append(message);
		if (!message.endsWith("\n")) {
			sb.append(System.lineSeparator());
		}

		return sb.toString();
	}

	public static Logger getLogger (final Class<?> cls) {
		return new Logger(cls);
	}
}
