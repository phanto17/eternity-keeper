package uk.me.mantas.eternity.handlers;

import com.google.common.reflect.ClassPath.ClassInfo;
import org.cef.callback.CefQueryCallback;
import org.json.JSONObject;
import uk.me.mantas.eternity.EKUtils;
import uk.me.mantas.eternity.environment.Environment;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;

public class GetGameStructures extends BridgeHandler {
	public GetGameStructures () {
		super(Lane.WORKER);
	}

	@Override
	protected void handle (final String request, final CefQueryCallback callback) {
		final Environment environment = Environment.getInstance();
		final Set<ClassInfo> wrappedClasses =
			environment.classFinder().allClassesInPackage(environment.config().gameStructuresPkg());
		final Class<?>[] classes =
			wrappedClasses.stream().map(ClassInfo::load).toArray(Class[]::new);
		final Set<Class<?>> enums = findEnums(classes);

		callback.success(enumsToJSON(enums));
	}

	private static Set<Class<?>> findEnums (final Class<?>[] haystack) {
		final Set<Class<?>> enums = new HashSet<>();
		for (final Class<?> cls : haystack) {
			if (cls.isEnum()) {
				enums.add(cls);
			}

			enums.addAll(findEnums(cls.getDeclaredClasses()));
		}

		return enums;
	}

	private static String enumsToJSON (final Set<Class<?>> enums) {
		final JSONObject json = new JSONObject();
		for (final Class<?> enm : enums) {
			final String[] constants =
				Arrays.stream(enm.getEnumConstants())
					.map(EKUtils::enumConstantName)
					.filter(Optional::isPresent)
					.map(Optional::get)
					.toArray(String[]::new);
			json.put(enm.getName(), constants);
		}

		return json.toString();
	}
}
