package dev.jason.gboardpatches.extension.covalbridge;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.drawable.Icon;
import android.util.DisplayMetrics;

import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;

import dev.jason.gboardpatches.extension.settings.GboardPatchesIcons;

/**
 * Registers the "+1" Coval Bridge quick-action entry in Gboard's 4-grid Access Point drawer.
 *
 * <p>Uses a self-drawn monochrome vector {@link Icon} so it never depends on version-specific
 * target APK drawable resource IDs.
 */
public final class GboardCovalBridgeAccessPointContribution {
    public static final GboardCovalBridgeAccessPointContribution INSTANCE =
            new GboardCovalBridgeAccessPointContribution();
    public static final String TOKEN = "coval_bridge";
    static final String ENGLISH_LABEL = "Coval Bridge";

    private static final float ICON_SIZE_DP = 24f;
    private static final float VIEWPORT_24 = 24f;
    // Material "lan" / hub-link glyph (24x24 viewport), matches GboardPatchesIcons.LAN.
    private static final String PATH_COVAL_LINK =
            "M13 22h8v-7h-3v-4h-5V9h3V2H8v7h3v2H6v4H3v7h8v-7H8v-2h8v2h-3z";

    private static volatile Handles handles;

    private GboardCovalBridgeAccessPointContribution() {
    }

    public Object extendOrderCatalog(Context context, Object original) {
        try {
            if (!GboardCovalBridgeSettings.isEnabled(context)
                    || !(original instanceof Set<?> collection)) {
                return original;
            }
            Class<?> immutableCollection = Class.forName(
                    "xaf", false, original.getClass().getClassLoader());
            if (!immutableCollection.isInstance(original)) {
                return original;
            }
            List<String> values = copyStrings(collection);
            if (values.size() != collection.size() || values.contains(TOKEN)) {
                return original;
            }
            values.add(TOKEN);
            Method copy = immutableCollection.getDeclaredMethod("n", Collection.class);
            if (copy.getReturnType() != immutableCollection
                    || !Modifier.isStatic(copy.getModifiers())) {
                return original;
            }
            copy.setAccessible(true);
            return copy.invoke(null, values);
        } catch (Throwable ignored) {
            return original;
        }
    }

    public void register(Object controller, Context context) {
        try {
            if (controller == null || context == null
                    || !GboardCovalBridgeSettings.isEnabled(context)) {
                return;
            }
            Icon icon = createIcon(context);
            if (icon == null) {
                return;
            }
            Context application = context.getApplicationContext();
            Context safeContext = application != null ? application : context;
            Handles active = handles(controller.getClass().getClassLoader());
            if (!active.controllerClass.isInstance(controller)) {
                return;
            }
            Object builder = active.descriptorBuilderFactory.invoke(null);
            active.builderTokenMethod.invoke(builder, TOKEN);
            active.builderIconResourceMethod.invoke(builder, 0);
            active.builderIconObjectField.set(builder, icon);
            active.builderLabelTextField.set(builder, label(safeContext));
            active.builderRunnableMethod.invoke(builder, new TriggerAction(safeContext));
            Object descriptor = active.builderBuildMethod.invoke(builder);
            active.controllerRegisterMethod.invoke(controller, descriptor, false);
        } catch (Throwable ignored) {
            // A synthetic Access Point must fail closed.
        }
    }

    static String label(Context context) {
        return GboardCovalBridgeStrings.apLabel();
    }

    static Icon createIcon(Context context) {
        if (context == null) {
            return null;
        }
        try {
            DisplayMetrics metrics = context.getResources().getDisplayMetrics();
            int sizePx = Math.max(1, Math.round(ICON_SIZE_DP * metrics.density));
            Path source = GboardPatchesIcons.parsePathData(PATH_COVAL_LINK);
            Path scaled = new Path();
            Matrix matrix = new Matrix();
            float scale = sizePx / VIEWPORT_24;
            matrix.setScale(scale, scale);
            source.transform(matrix, scaled);

            Bitmap bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888);
            if (metrics.densityDpi > 0) {
                bitmap.setDensity(metrics.densityDpi);
            }
            Canvas canvas = new Canvas(bitmap);
            Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Color.WHITE);
            canvas.drawPath(scaled, paint);
            return Icon.createWithBitmap(bitmap);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static List<String> copyStrings(Collection<?> values) {
        List<String> result = new ArrayList<>();
        if (values != null) {
            for (Object value : values) {
                if (value instanceof String stringValue && !result.contains(stringValue)) {
                    result.add(stringValue);
                }
            }
        }
        return result;
    }

    private static Handles handles(ClassLoader classLoader) throws Throwable {
        Handles current = handles;
        if (current != null && current.classLoader == classLoader) {
            return current;
        }
        synchronized (GboardCovalBridgeAccessPointContribution.class) {
            current = handles;
            if (current == null || current.classLoader != classLoader) {
                current = Handles.resolve(classLoader);
                handles = current;
            }
            return current;
        }
    }

    private static final class TriggerAction implements Runnable {
        private final WeakReference<Context> contextReference;

        TriggerAction(Context context) {
            contextReference = new WeakReference<>(context);
        }

        @Override
        public void run() {
            Context context = contextReference.get();
            if (context == null) {
                return;
            }
            if (GboardCovalBridgeSettings.isPaired(context)) {
                if (GboardCovalBridgeRuntime.isConnected()) {
                    GboardCovalBridgeRuntime.notifyConnectedStatus(context);
                } else {
                    GboardCovalBridgeRuntime.resetBackoffAndReconnect(context);
                }
            } else {
                GboardCovalBridgeRuntime.triggerPairingFromUi(context);
            }
        }
    }

    private static final class Handles {
        final ClassLoader classLoader;
        final Class<?> controllerClass;
        final Method descriptorBuilderFactory;
        final Method builderTokenMethod;
        final Method builderIconResourceMethod;
        final Field builderIconObjectField;
        final Field builderLabelTextField;
        final Method builderRunnableMethod;
        final Method builderBuildMethod;
        final Method controllerRegisterMethod;

        Handles(ClassLoader classLoader,
                Class<?> controllerClass,
                Method descriptorBuilderFactory,
                Method builderTokenMethod,
                Method builderIconResourceMethod,
                Field builderIconObjectField,
                Field builderLabelTextField,
                Method builderRunnableMethod,
                Method builderBuildMethod,
                Method controllerRegisterMethod) {
            this.classLoader = classLoader;
            this.controllerClass = controllerClass;
            this.descriptorBuilderFactory = descriptorBuilderFactory;
            this.builderTokenMethod = builderTokenMethod;
            this.builderIconResourceMethod = builderIconResourceMethod;
            this.builderIconObjectField = builderIconObjectField;
            this.builderLabelTextField = builderLabelTextField;
            this.builderRunnableMethod = builderRunnableMethod;
            this.builderBuildMethod = builderBuildMethod;
            this.controllerRegisterMethod = controllerRegisterMethod;
        }

        static Handles resolve(ClassLoader classLoader) throws Throwable {
            Class<?> descriptor = Class.forName("mvd", false, classLoader);
            Class<?> builder = Class.forName("muy", false, classLoader);
            Class<?> controller = Class.forName("myf", false, classLoader);
            Method descriptorBuilderFactory = method(descriptor, "c", builder, true);
            Method builderTokenMethod = method(builder, "l", void.class, false, String.class);
            Method builderIconResourceMethod = method(builder, "i", void.class, false, int.class);
            Field builderIconObjectField = field(builder, "c", Icon.class);
            Field builderLabelTextField = field(builder, "d", String.class);
            Method builderRunnableMethod = method(builder, "q", void.class, false, Runnable.class);
            Method builderBuildMethod = method(builder, "a", descriptor, false);
            Method controllerRegisterMethod = method(
                    controller, "g", void.class, false, descriptor, boolean.class);
            return new Handles(
                    classLoader,
                    controller,
                    descriptorBuilderFactory,
                    builderTokenMethod,
                    builderIconResourceMethod,
                    builderIconObjectField,
                    builderLabelTextField,
                    builderRunnableMethod,
                    builderBuildMethod,
                    controllerRegisterMethod);
        }

        private static Field field(Class<?> owner, String name, Class<?> type)
                throws ReflectiveOperationException {
            Field field = owner.getDeclaredField(name);
            if (field.getType() != type || Modifier.isStatic(field.getModifiers())) {
                throw new NoSuchFieldException(owner.getName() + "." + name);
            }
            field.setAccessible(true);
            return field;
        }

        private static Method method(
                Class<?> owner, String name, Class<?> result, boolean isStatic, Class<?>... args)
                throws ReflectiveOperationException {
            Method method = owner.getDeclaredMethod(name, args);
            if (method.getReturnType() != result
                    || Modifier.isStatic(method.getModifiers()) != isStatic) {
                throw new NoSuchMethodException(owner.getName() + "." + name);
            }
            method.setAccessible(true);
            return method;
        }
    }
}
