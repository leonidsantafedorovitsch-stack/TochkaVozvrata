package com.tochkavozvrata.app;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.hardware.GeomagneticField;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Bundle;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.speech.tts.TextToSpeech;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class MainActivity extends Activity implements LocationListener, SensorEventListener {

    private static final int REQ_LOCATION = 1001;
    private static final String PREFS = "tochka_vozvrata";
    private static final String KEY_POINTS = "points_json";

    private LocationManager locationManager;
    private SensorManager sensorManager;
    private Sensor rotationSensor;
    private Sensor orientationSensor;
    private TextToSpeech tts;
    private boolean ttsReady = false;

    private Location currentLocation = null;
    private Point targetPoint = null;
    private final List<Point> points = new ArrayList<>();
    private final List<Location> track = new ArrayList<>();

    private boolean hasHeading = false;
    private double headingDeg = 0.0;
    private boolean hasSmooth = false;
    private double smoothSin = 0.0;
    private double smoothCos = 1.0;
    private boolean locationStarted = false;
    private boolean arrived = false;
    private long lastUiMs = 0L;
    private long lastListMs = 0L;
    private long lastVibrateMs = 0L;
    private long lastVoiceMs = 0L;
    private float density = 1f;

    private String selectedType = "Машина";
    private final String[] typeNames = new String[]{"Машина", "Палатка", "Парковка", "Грибы", "Другое"};
    private final String[] typeIcons = new String[]{"🚗", "⛺", "🅿️", "🍄", "📍"};
    private final List<Button> typeButtons = new ArrayList<>();

    private ScrollView scrollView;
    private TextView statusText;
    private TextView distanceText;
    private TextView hintText;
    private TextView typeText;
    private EditText nameEdit;
    private LinearLayout pointsLayout;
    private RadarView radarView;
    private CheckBox vibrationCheck;
    private CheckBox voiceCheck;

    private static class Point {
        String name;
        String type;
        double lat;
        double lon;
        long time;

        Point(String name, String type, double lat, double lon, long time) {
            this.name = name;
            this.type = type;
            this.lat = lat;
            this.lon = lon;
            this.time = time;
        }

        Location toLocation() {
            Location loc = new Location("point");
            loc.setLatitude(lat);
            loc.setLongitude(lon);
            loc.setTime(time);
            return loc;
        }

        String icon() {
            if ("Машина".equals(type)) return "🚗";
            if ("Палатка".equals(type)) return "⛺";
            if ("Парковка".equals(type)) return "🅿️";
            if ("Грибы".equals(type)) return "🍄";
            return "📍";
        }
    }

    private class RadarView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        RadarView(Context context) {
            super(context);
            setBackgroundColor(Color.rgb(16, 20, 24));
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            int w = getWidth();
            int h = getHeight();
            float cx = w / 2f;
            float cy = h / 2f;
            float radius = Math.min(w, h) / 2f - 18f * density;
            if (radius < 40f) radius = 40f;

            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Color.rgb(22, 32, 42));
            canvas.drawCircle(cx, cy, radius, paint);

            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(2f * density);
            paint.setColor(Color.rgb(58, 74, 90));
            canvas.drawCircle(cx, cy, radius, paint);
            canvas.drawCircle(cx, cy, radius * 2f / 3f, paint);
            canvas.drawCircle(cx, cy, radius / 3f, paint);
            canvas.drawLine(cx - radius, cy, cx + radius, cy, paint);
            canvas.drawLine(cx, cy - radius, cx, cy + radius, paint);

            double maxScale = 100.0;
            double targetDistance = -1.0;
            double targetRelative = 0.0;
            double deviation = 0.0;
            if (currentLocation != null && targetPoint != null) {
                Location targetLoc = targetPoint.toLocation();
                targetDistance = currentLocation.distanceTo(targetLoc);
                double bearing = normalizeDeg(currentLocation.bearingTo(targetLoc));
                targetRelative = hasHeading ? normalizeDeg(bearing - headingDeg) : bearing;
                deviation = signedDeviation(targetRelative);
                if (targetDistance * 1.15 > maxScale) maxScale = targetDistance * 1.15;
            }
            float scale = (float) (radius / maxScale);

            // Track dots and line
            if (currentLocation != null && track.size() > 1) {
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(3f * density);
                paint.setColor(Color.rgb(127, 179, 213));
                float prevX = 0f;
                float prevY = 0f;
                boolean hasPrev = false;
                for (Location loc : track) {
                    float[] xy = relativeXY(loc, cx, cy, radius, scale);
                    if (hasPrev) canvas.drawLine(prevX, prevY, xy[0], xy[1], paint);
                    prevX = xy[0];
                    prevY = xy[1];
                    hasPrev = true;
                }
            }

            // North marker
            double northRelative = hasHeading ? normalizeDeg(-headingDeg) : 0.0;
            float[] northXY = polarXY(cx, cy, radius * 0.88f, northRelative);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Color.rgb(255, 90, 90));
            paint.setTextAlign(Paint.Align.CENTER);
            paint.setTextSize(20f * density);
            paint.setFakeBoldText(true);
            canvas.drawText("С", northXY[0], northXY[1] + 7f * density, paint);
            paint.setFakeBoldText(false);

            if (targetPoint != null && currentLocation != null) {
                int arrowColor = deviationColor(deviation);
                float arrowLen = radius * 0.72f;
                float[] tip = polarXY(cx, cy, arrowLen, targetRelative);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeCap(Paint.Cap.ROUND);
                paint.setStrokeWidth(11f * density);
                paint.setColor(arrowColor);
                canvas.drawLine(cx, cy, tip[0], tip[1], paint);
                float headLen = 30f * density;
                float[] head1 = polarXY(tip[0], tip[1], headLen, targetRelative + 150.0);
                float[] head2 = polarXY(tip[0], tip[1], headLen, targetRelative - 150.0);
                canvas.drawLine(tip[0], tip[1], head1[0], head1[1], paint);
                canvas.drawLine(tip[0], tip[1], head2[0], head2[1], paint);

                float targetR = Math.min(radius * 0.94f, (float) targetDistance * scale);
                float[] targetXY = polarXY(cx, cy, targetR, targetRelative);
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(Color.WHITE);
                canvas.drawCircle(targetXY[0], targetXY[1], 9f * density, paint);
                paint.setColor(arrowColor);
                canvas.drawCircle(targetXY[0], targetXY[1], 6f * density, paint);
            } else {
                float[] tip = polarXY(cx, cy, radius * 0.58f, northRelative);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeCap(Paint.Cap.ROUND);
                paint.setStrokeWidth(8f * density);
                paint.setColor(Color.rgb(255, 90, 90));
                canvas.drawLine(cx, cy, tip[0], tip[1], paint);
            }

            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Color.WHITE);
            canvas.drawCircle(cx, cy, 7f * density, paint);

            paint.setColor(Color.rgb(170, 185, 200));
            paint.setTextSize(14f * density);
            paint.setTextAlign(Paint.Align.CENTER);
            String scaleLabel = "Круг: " + formatDistance(maxScale);
            canvas.drawText(scaleLabel, cx, cy + radius + 16f * density, paint);
        }

        private float[] polarXY(float cx, float cy, float dist, double relativeDeg) {
            double rad = Math.toRadians(relativeDeg);
            float x = cx + (float) (Math.sin(rad) * dist);
            float y = cy - (float) (Math.cos(rad) * dist);
            return new float[]{x, y};
        }

        private float[] relativeXY(Location loc, float cx, float cy, float radius, float scale) {
            double dist = currentLocation.distanceTo(loc);
            double bearing = normalizeDeg(currentLocation.bearingTo(loc));
            double relative = hasHeading ? normalizeDeg(bearing - headingDeg) : bearing;
            float r = Math.min(radius * 0.96f, (float) dist * scale);
            return polarXY(cx, cy, r, relative);
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        density = getResources().getDisplayMetrics().density;
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        locationManager = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
        sensorManager = (SensorManager) getSystemService(Context.SENSOR_SERVICE);
        if (sensorManager != null) {
            rotationSensor = sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR);
            orientationSensor = sensorManager.getDefaultSensor(Sensor.TYPE_ORIENTATION);
        }

        tts = new TextToSpeech(this, status -> {
            if (status == TextToSpeech.SUCCESS) {
                int result = tts.setLanguage(new Locale("ru", "RU"));
                ttsReady = result != TextToSpeech.LANG_MISSING_DATA
                        && result != TextToSpeech.LANG_NOT_SUPPORTED;
            }
        });

        loadPoints();
        buildUi();
        refreshPoints();
        updateUi(true);
    }

    private int dp(int value) {
        return Math.round(value * density);
    }

    private TextView makeText(String text, int sizeSp, int color, boolean bold) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(sizeSp);
        tv.setTextColor(color);
        if (bold) tv.setTypeface(tv.getTypeface(), android.graphics.Typeface.BOLD);
        tv.setPadding(0, dp(4), 0, dp(4));
        return tv;
    }

    private Button makeButton(String text, int bgColor) {
        Button button = new Button(this);
        button.setText(text);
        button.setTextSize(18);
        button.setTextColor(Color.WHITE);
        button.setBackgroundColor(bgColor);
        button.setMinHeight(dp(58));
        button.setAllCaps(false);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMargins(0, dp(6), 0, dp(6));
        button.setLayoutParams(params);
        return button;
    }

    private void buildUi() {
        scrollView = new ScrollView(this);
        scrollView.setBackgroundColor(Color.rgb(16, 20, 24));
        scrollView.setFillViewport(true);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(20), dp(16), dp(28));
        scrollView.addView(root, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView title = makeText("🧭 Точка возврата", 30, Color.WHITE, true);
        root.addView(title);

        statusText = makeText("GPS: ещё не включён", 16, Color.rgb(190, 205, 220), false);
        root.addView(statusText);

        radarView = new RadarView(this);
        LinearLayout.LayoutParams radarParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(350));
        radarParams.setMargins(0, dp(8), 0, dp(4));
        radarView.setLayoutParams(radarParams);
        root.addView(radarView);

        distanceText = makeText("Точка не выбрана", 36, Color.WHITE, true);
        distanceText.setGravity(Gravity.CENTER);
        root.addView(distanceText);

        hintText = makeText("Отметь точку, потом нажми «Вести обратно»", 21,
                Color.rgb(190, 205, 220), false);
        hintText.setGravity(Gravity.CENTER);
        root.addView(hintText);

        TextView holdHint = makeText("Держи телефон горизонтально, как компас. Если стрелка врёт, покрути телефон восьмёркой.",
                14, Color.rgb(150, 165, 180), false);
        holdHint.setGravity(Gravity.CENTER);
        root.addView(holdHint);

        Button enableButton = makeButton("Включить GPS и компас", Color.rgb(38, 92, 140));
        enableButton.setOnClickListener(v -> enableGpsAndCompass());
        root.addView(enableButton);

        typeText = makeText("Тип точки: Машина", 17, Color.WHITE, true);
        root.addView(typeText);

        LinearLayout typeRow = new LinearLayout(this);
        typeRow.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < typeNames.length; i++) {
            final String typeName = typeNames[i];
            Button typeButton = new Button(this);
            typeButton.setText(typeIcons[i]);
            typeButton.setTextSize(22);
            typeButton.setMinHeight(dp(56));
            typeButton.setAllCaps(false);
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            p.setMargins(dp(2), dp(4), dp(2), dp(4));
            typeButton.setLayoutParams(p);
            typeButton.setOnClickListener(v -> {
                selectedType = typeName;
                updateTypeButtons();
            });
            typeButtons.add(typeButton);
            typeRow.addView(typeButton);
        }
        root.addView(typeRow);
        updateTypeButtons();

        nameEdit = new EditText(this);
        nameEdit.setHint("Название, например: Машина у дороги");
        nameEdit.setTextColor(Color.WHITE);
        nameEdit.setHintTextColor(Color.rgb(140, 155, 170));
        nameEdit.setTextSize(17);
        nameEdit.setMinHeight(dp(56));
        nameEdit.setPadding(dp(12), dp(8), dp(12), dp(8));
        nameEdit.setBackgroundColor(Color.rgb(30, 40, 52));
        LinearLayout.LayoutParams nameParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        nameParams.setMargins(0, dp(6), 0, dp(6));
        nameEdit.setLayoutParams(nameParams);
        root.addView(nameEdit);

        Button markButton = makeButton("📍 Отметить здесь", Color.rgb(34, 130, 76));
        markButton.setTextSize(22);
        markButton.setOnClickListener(v -> markPoint());
        root.addView(markButton);

        vibrationCheck = new CheckBox(this);
        vibrationCheck.setText("Вибрация при сильном отклонении");
        vibrationCheck.setTextColor(Color.WHITE);
        vibrationCheck.setTextSize(16);
        vibrationCheck.setChecked(true);
        root.addView(vibrationCheck);

        voiceCheck = new CheckBox(this);
        voiceCheck.setText("Голосовые подсказки");
        voiceCheck.setTextColor(Color.WHITE);
        voiceCheck.setTextSize(16);
        voiceCheck.setChecked(false);
        root.addView(voiceCheck);

        Button shareButton = makeButton("Поделиться координатами", Color.rgb(58, 74, 90));
        shareButton.setOnClickListener(v -> shareCoordinates());
        root.addView(shareButton);

        Button stopButton = makeButton("Стоп, убрать цель", Color.rgb(90, 58, 58));
        stopButton.setOnClickListener(v -> {
            targetPoint = null;
            arrived = false;
            updateUi(true);
            refreshPoints();
        });
        root.addView(stopButton);

        TextView pointsTitle = makeText("Сохранённые точки", 22, Color.WHITE, true);
        pointsTitle.setPadding(0, dp(16), 0, dp(4));
        root.addView(pointsTitle);

        pointsLayout = new LinearLayout(this);
        pointsLayout.setOrientation(LinearLayout.VERTICAL);
        root.addView(pointsLayout);

        setContentView(scrollView);
    }

    private void updateTypeButtons() {
        typeText.setText("Тип точки: " + selectedType);
        for (int i = 0; i < typeButtons.size(); i++) {
            boolean selected = typeNames[i].equals(selectedType);
            typeButtons.get(i).setBackgroundColor(selected
                    ? Color.rgb(34, 130, 76) : Color.rgb(38, 50, 64));
        }
    }

    private void enableGpsAndCompass() {
        startCompass();
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION
            }, REQ_LOCATION);
        } else {
            startLocation();
        }
        updateUi(true);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_LOCATION) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                startLocation();
                Toast.makeText(this, "GPS включён", Toast.LENGTH_SHORT).show();
            } else {
                Toast.makeText(this,
                        "Без геолокации приложение не сможет отметить точку. Включи её в настройках приложения.",
                        Toast.LENGTH_LONG).show();
            }
            updateUi(true);
        }
    }

    private void startLocation() {
        if (locationManager == null || locationStarted) return;
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                != PackageManager.PERMISSION_GRANTED
                && checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)
                != PackageManager.PERMISSION_GRANTED) {
            return;
        }
        try {
            Location last = null;
            try {
                last = locationManager.getLastKnownLocation(LocationManager.GPS_PROVIDER);
            } catch (Exception ignored) {
            }
            if (last == null) {
                try {
                    last = locationManager.getLastKnownLocation(LocationManager.NETWORK_PROVIDER);
                } catch (Exception ignored) {
                }
            }
            if (last != null) onLocationChanged(last);

            boolean any = false;
            if (locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                locationManager.requestLocationUpdates(
                        LocationManager.GPS_PROVIDER, 1000L, 1f, this);
                any = true;
            }
            if (locationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                locationManager.requestLocationUpdates(
                        LocationManager.NETWORK_PROVIDER, 2000L, 2f, this);
                any = true;
            }
            locationStarted = any;
            if (!any) {
                Toast.makeText(this, "Включи геолокацию в настройках телефона",
                        Toast.LENGTH_LONG).show();
            }
        } catch (SecurityException e) {
            Toast.makeText(this, "Нет разрешения на геолокацию", Toast.LENGTH_LONG).show();
        }
    }

    private void startCompass() {
        if (sensorManager == null) return;
        Sensor sensor = rotationSensor != null ? rotationSensor : orientationSensor;
        if (sensor != null) {
            sensorManager.registerListener(this, sensor, SensorManager.SENSOR_DELAY_UI);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        startCompass();
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                == PackageManager.PERMISSION_GRANTED) {
            startLocation();
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (sensorManager != null) sensorManager.unregisterListener(this);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (locationManager != null) {
            try {
                locationManager.removeUpdates(this);
            } catch (Exception ignored) {
            }
        }
        if (sensorManager != null) sensorManager.unregisterListener(this);
        if (tts != null) {
            tts.stop();
            tts.shutdown();
        }
    }

    @Override
    public void onLocationChanged(Location location) {
        if (location == null) return;
        if (currentLocation != null
                && location.hasAccuracy() && currentLocation.hasAccuracy()
                && location.getAccuracy() > 80f
                && currentLocation.getAccuracy() <= 30f
                && location.getTime() - currentLocation.getTime() < 15000L) {
            return;
        }
        currentLocation = new Location(location);
        if (track.isEmpty()
                || track.get(track.size() - 1).distanceTo(currentLocation) >= 5f) {
            track.add(new Location(currentLocation));
            if (track.size() > 5000) track.remove(0);
        }
        long now = System.currentTimeMillis();
        if (now - lastListMs > 5000L) {
            lastListMs = now;
            refreshPoints();
        }
        updateUi(false);
    }

    @Override
    public void onStatusChanged(String provider, int status, Bundle extras) {
    }

    @Override
    public void onProviderEnabled(String provider) {
        updateUi(true);
    }

    @Override
    public void onProviderDisabled(String provider) {
        updateUi(true);
    }

    @Override
    public void onSensorChanged(SensorEvent event) {
        double azimuth;
        if (event.sensor.getType() == Sensor.TYPE_ROTATION_VECTOR) {
            float[] matrix = new float[9];
            float[] orientation = new float[3];
            SensorManager.getRotationMatrixFromVector(matrix, event.values);
            SensorManager.getOrientation(matrix, orientation);
            azimuth = Math.toDegrees(orientation[0]);
        } else if (event.sensor.getType() == Sensor.TYPE_ORIENTATION) {
            azimuth = event.values[0];
        } else {
            return;
        }

        if (currentLocation != null) {
            GeomagneticField field = new GeomagneticField(
                    (float) currentLocation.getLatitude(),
                    (float) currentLocation.getLongitude(),
                    (float) currentLocation.getAltitude(),
                    System.currentTimeMillis());
            azimuth += field.getDeclination();
        }
        azimuth = normalizeDeg(azimuth);

        double rad = Math.toRadians(azimuth);
        double sin = Math.sin(rad);
        double cos = Math.cos(rad);
        if (!hasSmooth) {
            smoothSin = sin;
            smoothCos = cos;
            hasSmooth = true;
        } else {
            smoothSin = smoothSin * 0.85 + sin * 0.15;
            smoothCos = smoothCos * 0.85 + cos * 0.15;
        }
        headingDeg = normalizeDeg(Math.toDegrees(Math.atan2(smoothSin, smoothCos)));
        hasHeading = true;
        updateUi(false);
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {
    }

    private void markPoint() {
        if (currentLocation == null) {
            Toast.makeText(this,
                    "Сначала нажми «Включить GPS и компас» и дождись координат",
                    Toast.LENGTH_LONG).show();
            return;
        }
        String name = nameEdit.getText().toString().trim();
        if (name.isEmpty()) {
            String time = new SimpleDateFormat("HH:mm", Locale.getDefault()).format(new Date());
            name = selectedType + " " + time;
        }
        Point point = new Point(name, selectedType,
                currentLocation.getLatitude(), currentLocation.getLongitude(),
                System.currentTimeMillis());
        points.add(0, point);
        targetPoint = point;
        arrived = false;
        nameEdit.setText("");
        savePoints();
        refreshPoints();
        updateUi(true);
        Toast.makeText(this, "Точка сохранена: " + name, Toast.LENGTH_LONG).show();
    }

    private void refreshPoints() {
        if (pointsLayout == null) return;
        pointsLayout.removeAllViews();
        if (points.isEmpty()) {
            TextView empty = makeText("Пока пусто. Встань у машины и нажми «Отметить здесь».",
                    16, Color.rgb(170, 185, 200), false);
            pointsLayout.addView(empty);
            return;
        }
        SimpleDateFormat format = new SimpleDateFormat("dd.MM HH:mm", Locale.getDefault());
        for (Point point : points) {
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setPadding(dp(12), dp(10), dp(12), dp(10));
            card.setBackgroundColor(point == targetPoint
                    ? Color.rgb(28, 62, 44) : Color.rgb(30, 40, 52));
            LinearLayout.LayoutParams cardParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            cardParams.setMargins(0, dp(5), 0, dp(5));
            card.setLayoutParams(cardParams);

            String distancePart = "";
            if (currentLocation != null) {
                double dist = currentLocation.distanceTo(point.toLocation());
                distancePart = " • " + formatDistance(dist);
            }
            TextView info = makeText(point.icon() + " " + point.name + distancePart
                            + "\n" + format.format(new Date(point.time)),
                    18, Color.WHITE, true);
            card.addView(info);

            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);

            Button goButton = new Button(this);
            goButton.setText("➡️ Вести обратно");
            goButton.setTextSize(17);
            goButton.setTextColor(Color.WHITE);
            goButton.setBackgroundColor(Color.rgb(34, 130, 76));
            goButton.setMinHeight(dp(54));
            goButton.setAllCaps(false);
            LinearLayout.LayoutParams goParams = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 2f);
            goParams.setMargins(0, dp(6), dp(6), 0);
            goButton.setLayoutParams(goParams);
            goButton.setOnClickListener(v -> {
                targetPoint = point;
                arrived = false;
                lastVoiceMs = 0L;
                refreshPoints();
                updateUi(true);
                scrollView.smoothScrollTo(0, 0);
                Toast.makeText(this, "Веду к точке: " + point.name,
                        Toast.LENGTH_SHORT).show();
            });
            row.addView(goButton);

            Button deleteButton = new Button(this);
            deleteButton.setText("Удалить");
            deleteButton.setTextSize(16);
            deleteButton.setTextColor(Color.WHITE);
            deleteButton.setBackgroundColor(Color.rgb(90, 58, 58));
            deleteButton.setMinHeight(dp(54));
            deleteButton.setAllCaps(false);
            LinearLayout.LayoutParams delParams = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            delParams.setMargins(0, dp(6), 0, 0);
            deleteButton.setLayoutParams(delParams);
            deleteButton.setOnClickListener(v -> {
                if (targetPoint == point) targetPoint = null;
                points.remove(point);
                savePoints();
                refreshPoints();
                updateUi(true);
            });
            row.addView(deleteButton);

            card.addView(row);
            pointsLayout.addView(card);
        }
    }

    private void updateUi(boolean force) {
        long now = System.currentTimeMillis();
        if (!force && now - lastUiMs < 120L) return;
        lastUiMs = now;
        if (statusText == null) return;

        StringBuilder status = new StringBuilder();
        if (currentLocation == null) {
            status.append("GPS: нет координат. Выйди под открытое небо и нажми «Включить GPS и компас».");
        } else {
            status.append(String.format(new Locale("ru", "RU"),
                    "GPS: %.6f, %.6f", currentLocation.getLatitude(),
                    currentLocation.getLongitude()));
            if (currentLocation.hasAccuracy()) {
                status.append(String.format(new Locale("ru", "RU"),
                        " • точность ±%.0f м", currentLocation.getAccuracy()));
                if (currentLocation.getAccuracy() > 30f) {
                    status.append("\n⚠️ Слабый сигнал GPS, точность низкая");
                }
            }
        }
        status.append(hasHeading
                ? String.format(new Locale("ru", "RU"), "\nКомпас: %.0f°", headingDeg)
                : "\nКомпас: нет данных");
        statusText.setText(status.toString());

        if (targetPoint == null) {
            distanceText.setText("Точка не выбрана");
            hintText.setText("Отметь точку или нажми «Вести обратно»");
            hintText.setTextColor(Color.rgb(190, 205, 220));
        } else if (currentLocation == null) {
            distanceText.setText(targetPoint.icon() + " " + targetPoint.name);
            hintText.setText("Жду GPS");
            hintText.setTextColor(Color.rgb(255, 200, 90));
        } else {
            Location targetLoc = targetPoint.toLocation();
            double distance = currentLocation.distanceTo(targetLoc);
            double bearing = normalizeDeg(currentLocation.bearingTo(targetLoc));
            double relative = hasHeading ? normalizeDeg(bearing - headingDeg) : bearing;
            double deviation = signedDeviation(relative);

            distanceText.setText(formatDistance(distance));
            String hint;
            if (distance < 15.0) {
                hint = "✅ Вы на месте";
            } else if (!hasHeading) {
                hint = String.format(new Locale("ru", "RU"),
                        "Азимут к цели: %.0f°. Компас недоступен", bearing);
            } else if (Math.abs(deviation) <= 15.0) {
                hint = "Идите прямо";
            } else if (deviation > 0) {
                hint = String.format(new Locale("ru", "RU"),
                        "Поверните на %.0f° вправо", Math.abs(deviation));
            } else {
                hint = String.format(new Locale("ru", "RU"),
                        "Поверните на %.0f° влево", Math.abs(deviation));
            }
            hintText.setText(targetPoint.icon() + " " + targetPoint.name + "\n" + hint
                    + String.format(new Locale("ru", "RU"), "\nАзимут: %.0f°", bearing));
            hintText.setTextColor(deviationColor(deviation));
            checkNavigation(distance, deviation, hint);
        }
        if (radarView != null) radarView.invalidate();
    }

    private void checkNavigation(double distance, double deviation, String hint) {
        long now = System.currentTimeMillis();
        if (distance < 15.0) {
            if (!arrived) {
                arrived = true;
                vibratePattern(new long[]{0L, 250L, 120L, 250L, 120L, 400L});
                if (voiceCheck != null && voiceCheck.isChecked()) speak("Вы на месте");
                Toast.makeText(this, "Вы на месте", Toast.LENGTH_LONG).show();
            }
            return;
        }
        if (distance > 30.0) arrived = false;

        if (vibrationCheck != null && vibrationCheck.isChecked()
                && Math.abs(deviation) > 60.0
                && now - lastVibrateMs > 10000L) {
            lastVibrateMs = now;
            vibratePattern(new long[]{0L, 200L});
        }
        if (voiceCheck != null && voiceCheck.isChecked()
                && now - lastVoiceMs > 30000L) {
            lastVoiceMs = now;
            speak("До цели " + formatDistance(distance) + ". " + hint);
        }
    }

    private void vibratePattern(long[] pattern) {
        Vibrator vibrator = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
        if (vibrator != null && vibrator.hasVibrator()) {
            vibrator.vibrate(VibrationEffect.createWaveform(pattern, -1));
        }
    }

    private void speak(String text) {
        if (ttsReady && tts != null) {
            tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "navigation");
        }
    }

    private void shareCoordinates() {
        if (currentLocation == null) {
            Toast.makeText(this, "Сначала включи GPS", Toast.LENGTH_SHORT).show();
            return;
        }
        String text = String.format(Locale.US,
                "Мои координаты: %.6f, %.6f\nhttps://maps.google.com/?q=%.6f,%.6f",
                currentLocation.getLatitude(), currentLocation.getLongitude(),
                currentLocation.getLatitude(), currentLocation.getLongitude());
        Intent intent = new Intent(Intent.ACTION_SEND);
        intent.setType("text/plain");
        intent.putExtra(Intent.EXTRA_TEXT, text);
        startActivity(Intent.createChooser(intent, "Поделиться координатами"));
    }

    private void loadPoints() {
        points.clear();
        SharedPreferences prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        String json = prefs.getString(KEY_POINTS, "[]");
        try {
            JSONArray array = new JSONArray(json);
            for (int i = 0; i < array.length(); i++) {
                JSONObject obj = array.getJSONObject(i);
                points.add(new Point(
                        obj.optString("name", "Точка"),
                        obj.optString("type", "Другое"),
                        obj.getDouble("lat"),
                        obj.getDouble("lon"),
                        obj.optLong("time", System.currentTimeMillis())));
            }
        } catch (JSONException ignored) {
            points.clear();
        }
    }

    private void savePoints() {
        JSONArray array = new JSONArray();
        try {
            for (Point point : points) {
                JSONObject obj = new JSONObject();
                obj.put("name", point.name);
                obj.put("type", point.type);
                obj.put("lat", point.lat);
                obj.put("lon", point.lon);
                obj.put("time", point.time);
                array.put(obj);
            }
        } catch (JSONException ignored) {
        }
        getSharedPreferences(PREFS, MODE_PRIVATE)
                .edit()
                .putString(KEY_POINTS, array.toString())
                .apply();
    }

    private static double normalizeDeg(double deg) {
        double result = deg % 360.0;
        if (result < 0) result += 360.0;
        return result;
    }

    private static double signedDeviation(double relativeDeg) {
        double relative = normalizeDeg(relativeDeg);
        return relative > 180.0 ? relative - 360.0 : relative;
    }

    private static int deviationColor(double deviation) {
        double abs = Math.abs(deviation);
        if (abs <= 15.0) return Color.rgb(70, 220, 130);
        if (abs <= 45.0) return Color.rgb(255, 200, 90);
        return Color.rgb(255, 90, 90);
    }

    private static String formatDistance(double meters) {
        if (meters < 1000.0) {
            return Math.round(meters) + " м";
        }
        return String.format(new Locale("ru", "RU"), "%.2f км", meters / 1000.0);
    }
}
