/**
 *  Eternity Keeper, a Pillars of Eternity save game editor.
 *  Copyright (C) 2026 the authors.
 *
 *  Eternity Keeper is free software: you can redistribute it and/or
 *  modify it under the terms of the GNU General Public License as
 *  published by the Free Software Foundation, either version 3 of the
 *  License, or (at your option) any later version.
 *
 *  Eternity Keeper is distributed in the hope that it will be useful,
 *  but WITHOUT ANY WARRANTY; without even the implied warranty of
 *  MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 *  GNU General Public License for more details.
 *
 *  You should have received a copy of the GNU General Public License
 *  along with this program.  If not, see <http://www.gnu.org/licenses/>.
 */

// Single CEF bridge invocation layer replacing raw window.<handler>({...})
// call sites with uniform JSON serialization, safe error parsing, and
// consistent cancellation handling.
var Rpc = (function () {
	var parseError = (response, fallback) => {
		var message = response || fallback || 'The request failed.';
		if (typeof response === 'string' && response.length > 0) {
			try {
				var parsed = JSON.parse(response);
				if (parsed && typeof parsed.error === 'string' && parsed.error.length > 0) {
					return parsed.error;
				}
			} catch (ignored) {}
		}

		return message;
	};

	var call = (handlerName, payload, options) => {
		options = options || {};
		var onSuccess = options.onSuccess || function () {};
		var onFailure = options.onFailure || function () {};
		var fn = typeof window !== 'undefined' ? window[handlerName] : null;

		if (typeof fn !== 'function') {
			onFailure(-1, 'Handler ' + handlerName + ' is not available.');
			return;
		}

		var request = typeof payload === 'string' ? payload : JSON.stringify(payload || {});
		var parseJson = options.parseJson !== false;

		fn({
			request: request
			, onSuccess: response => {
				if (!parseJson) {
					onSuccess(response);
					return;
				}

				var parsed;
				try {
					parsed = JSON.parse(response);
				} catch (e) {
					onFailure(-1, parseError(response, 'Unexpected reply from the editor.'));
					return;
				}

				if (options.rejectErrorField && parsed && parsed.error) {
					onFailure(-1, parsed.error);
					return;
				}

				onSuccess(parsed);
			}
			, onFailure: (code, response) => {
				if (options.ignoreCancelled && response === 'CANCELLED') {
					return;
				}

				onFailure(code, parseError(response, options.fallbackError));
			}
		});
	};

	return {
		call: call
		, parseError: parseError
	};
})();

if (typeof module !== 'undefined' && module.exports) {
	module.exports = Rpc;
}
