package com.example.ambulancedispatchnetwork;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.BitmapDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.widget.Button;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.android.volley.Request;
import com.android.volley.RequestQueue;
import com.android.volley.toolbox.JsonObjectRequest;
import com.android.volley.toolbox.Volley;
import com.google.android.gms.location.FusedLocationProviderClient;
import com.google.android.gms.location.LocationServices;
import com.google.android.gms.location.Priority;

import org.json.JSONArray;
import org.json.JSONObject;
import org.osmdroid.api.IMapController;
import org.osmdroid.config.Configuration;
import org.osmdroid.tileprovider.tilesource.TileSourceFactory;
import org.osmdroid.util.GeoPoint;
import org.osmdroid.views.MapView;
import org.osmdroid.views.overlay.Marker;
import org.osmdroid.views.overlay.Polygon;
import org.osmdroid.views.overlay.Polyline;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.Random;

public class MainActivity extends AppCompatActivity {

    private MapView mapView;

    private TextView titleText;
    private TextView statusText;
    private TextView routeInfoText;

    private Button callAmbulanceButton;
    private Button refreshLocationButton;
    private Button showHospitalsButton;

    private FusedLocationProviderClient fusedLocationClient;
    private RequestQueue requestQueue;

    private GeoPoint userPoint;
    private GeoPoint nearestAmbulancePoint;

    private boolean hospitalsVisible = false;
    private ArrayList<Marker> hospitalMarkers = new ArrayList<>();

    private ArrayList<GeoPoint> currentAmbulancePoints = new ArrayList<>();
    private ArrayList<RouteCandidate> routeCandidates = new ArrayList<>();
    private int completedRouteRequests = 0;

    private static class RouteCandidate {
        GeoPoint ambulancePoint;
        ArrayList<GeoPoint> routePoints;
        double distanceMeters;
        double durationSeconds;
        int ambulanceNumber;

        RouteCandidate(
                GeoPoint ambulancePoint,
                ArrayList<GeoPoint> routePoints,
                double distanceMeters,
                double durationSeconds,
                int ambulanceNumber
        ) {
            this.ambulancePoint = ambulancePoint;
            this.routePoints = routePoints;
            this.distanceMeters = distanceMeters;
            this.durationSeconds = durationSeconds;
            this.ambulanceNumber = ambulanceNumber;
        }
    }

    private final ActivityResultLauncher<String> locationPermissionLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), isGranted -> {
                if (isGranted) {
                    getUserCurrentLocation();
                } else {
                    Toast.makeText(this, "Location permission is required to use live location", Toast.LENGTH_LONG).show();
                    statusText.setText("Location permission denied");
                    routeInfoText.setText("Allow location permission to find ambulances near you.");
                }
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        Configuration.getInstance().setUserAgentValue(getPackageName());

        setContentView(R.layout.activity_main);

        mapView = findViewById(R.id.mapView);

        titleText = findViewById(R.id.titleText);
        statusText = findViewById(R.id.statusText);
        routeInfoText = findViewById(R.id.routeInfoText);

        callAmbulanceButton = findViewById(R.id.callAmbulanceButton);
        refreshLocationButton = findViewById(R.id.refreshLocationButton);
        showHospitalsButton = findViewById(R.id.showHospitalsButton);

        fusedLocationClient = LocationServices.getFusedLocationProviderClient(this);
        requestQueue = Volley.newRequestQueue(this);

        mapView.setTileSource(TileSourceFactory.MAPNIK);
        mapView.setMultiTouchControls(true);

        titleText.setText("🚑 Nearest Ambulance");
        statusText.setText("Getting your live location...");
        routeInfoText.setText("Please allow location access.");

        callAmbulanceButton.setOnClickListener(v -> {
            Intent intent = new Intent(Intent.ACTION_DIAL);
            intent.setData(Uri.parse("tel:108"));
            startActivity(intent);
        });

        refreshLocationButton.setOnClickListener(v -> {
            statusText.setText("Refreshing your location...");
            routeInfoText.setText("Searching again...");
            hospitalsVisible = false;
            hospitalMarkers.clear();
            showHospitalsButton.setText("Show Hospitals");
            getUserCurrentLocation();
        });

        showHospitalsButton.setOnClickListener(v -> {
            if (userPoint == null) {
                Toast.makeText(this, "Location not loaded yet", Toast.LENGTH_SHORT).show();
                return;
            }

            if (hospitalsVisible) {
                hideHospitals();
            } else {
                showHospitals();
            }
        });

        checkLocationPermission();
    }

    private void checkLocationPermission() {
        if (ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED) {
            getUserCurrentLocation();
        } else {
            locationPermissionLauncher.launch(Manifest.permission.ACCESS_FINE_LOCATION);
        }
    }

    private void getUserCurrentLocation() {
        if (ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.ACCESS_FINE_LOCATION
        ) != PackageManager.PERMISSION_GRANTED) {
            return;
        }

        fusedLocationClient.getCurrentLocation(
                Priority.PRIORITY_HIGH_ACCURACY,
                null
        ).addOnSuccessListener(location -> {
            if (location != null) {
                userPoint = new GeoPoint(location.getLatitude(), location.getLongitude());
                setupMapWithUserAndAmbulances();
            } else {
                Toast.makeText(this, "Could not get location. Turn on GPS and try again.", Toast.LENGTH_LONG).show();
                statusText.setText("GPS location unavailable");
                routeInfoText.setText("Turn on GPS and press Refresh.");
            }
        }).addOnFailureListener(e -> {
            Toast.makeText(this, "Location error: " + e.getMessage(), Toast.LENGTH_LONG).show();
            statusText.setText("Location error");
            routeInfoText.setText("Could not access your location.");
        });
    }

    private void setupMapWithUserAndAmbulances() {
        mapView.getOverlays().clear();

        hospitalsVisible = false;
        hospitalMarkers.clear();
        showHospitalsButton.setText("Show Hospitals");

        currentAmbulancePoints.clear();
        routeCandidates.clear();
        completedRouteRequests = 0;
        nearestAmbulancePoint = null;

        IMapController mapController = mapView.getController();
        mapController.setZoom(15.0);
        mapController.setCenter(userPoint);

        addUserLocationDot(userPoint);

        currentAmbulancePoints = generateRandomAmbulancesNearUser(userPoint, 5);

        for (int i = 0; i < currentAmbulancePoints.size(); i++) {
            addAmbulanceMarker(currentAmbulancePoints.get(i), "Ambulance " + (i + 1), false);
        }

        titleText.setText("🚑 Finding Fastest Ambulance");
        statusText.setText("5 ambulances nearby • Checking road ETA...");
        routeInfoText.setText("Comparing real road routes...");

        findBestAmbulanceByRoadRoute();
    }

    private void findBestAmbulanceByRoadRoute() {
        int totalAmbulances = currentAmbulancePoints.size();

        for (int i = 0; i < totalAmbulances; i++) {
            GeoPoint ambulancePoint = currentAmbulancePoints.get(i);
            requestRouteForCandidate(ambulancePoint, i + 1, totalAmbulances);
        }
    }

    private void requestRouteForCandidate(GeoPoint ambulancePoint, int ambulanceNumber, int totalAmbulances) {
        String url = "https://router.project-osrm.org/route/v1/driving/"
                + ambulancePoint.getLongitude() + "," + ambulancePoint.getLatitude()
                + ";"
                + userPoint.getLongitude() + "," + userPoint.getLatitude()
                + "?overview=full&geometries=geojson";

        JsonObjectRequest request = new JsonObjectRequest(
                Request.Method.GET,
                url,
                null,
                response -> {
                    try {
                        JSONArray routes = response.getJSONArray("routes");

                        if (routes.length() > 0) {
                            JSONObject route = routes.getJSONObject(0);

                            double distanceMeters = route.getDouble("distance");
                            double durationSeconds = route.getDouble("duration");

                            JSONObject geometry = route.getJSONObject("geometry");
                            JSONArray coordinates = geometry.getJSONArray("coordinates");

                            ArrayList<GeoPoint> routePoints = new ArrayList<>();

                            for (int i = 0; i < coordinates.length(); i++) {
                                JSONArray coord = coordinates.getJSONArray(i);

                                double longitude = coord.getDouble(0);
                                double latitude = coord.getDouble(1);

                                routePoints.add(new GeoPoint(latitude, longitude));
                            }

                            RouteCandidate candidate = new RouteCandidate(
                                    ambulancePoint,
                                    routePoints,
                                    distanceMeters,
                                    durationSeconds,
                                    ambulanceNumber
                            );

                            routeCandidates.add(candidate);
                        }

                    } catch (Exception e) {
                        e.printStackTrace();
                    }

                    completedRouteRequests++;
                    checkIfAllRoutesCompleted(totalAmbulances);
                },
                error -> {
                    completedRouteRequests++;
                    error.printStackTrace();
                    checkIfAllRoutesCompleted(totalAmbulances);
                }
        ) {
            @Override
            public Map<String, String> getHeaders() {
                Map<String, String> headers = new HashMap<>();
                headers.put("User-Agent", "AmbulanceDispatchNetwork/1.0");
                headers.put("Accept", "application/json");
                return headers;
            }
        };

        requestQueue.add(request);
    }

    private void checkIfAllRoutesCompleted(int totalAmbulances) {
        if (completedRouteRequests < totalAmbulances) {
            routeInfoText.setText("Checked " + completedRouteRequests + " of " + totalAmbulances + " routes...");
            return;
        }

        if (routeCandidates.isEmpty()) {
            statusText.setText("Could not compare routes");
            routeInfoText.setText("No valid road route found. Try Refresh.");
            Toast.makeText(this, "No valid road route found", Toast.LENGTH_LONG).show();
            return;
        }

        RouteCandidate bestCandidate = routeCandidates.get(0);

        for (RouteCandidate candidate : routeCandidates) {
            if (candidate.durationSeconds < bestCandidate.durationSeconds) {
                bestCandidate = candidate;
            }
        }

        nearestAmbulancePoint = bestCandidate.ambulancePoint;

        drawFinalBestRoute(bestCandidate);
    }

    private void drawFinalBestRoute(RouteCandidate bestCandidate) {
        mapView.getOverlays().clear();

        addUserLocationDot(userPoint);

        for (int i = 0; i < currentAmbulancePoints.size(); i++) {
            GeoPoint ambulance = currentAmbulancePoints.get(i);

            boolean isNearest = ambulance.equals(bestCandidate.ambulancePoint);

            if (isNearest) {
                addAmbulanceMarker(
                        ambulance,
                        "Ambulance " + bestCandidate.ambulanceNumber + " - Fastest",
                        true
                );
            } else {
                addAmbulanceMarker(
                        ambulance,
                        "Ambulance " + (i + 1),
                        false
                );
            }
        }

        Polyline roadLine = new Polyline();
        roadLine.setPoints(bestCandidate.routePoints);
        roadLine.setTitle("Fastest Road Route");
        roadLine.setWidth(9f);
        roadLine.getOutlinePaint().setColor(Color.rgb(211, 47, 47));

        mapView.getOverlays().add(roadLine);

        double distanceKm = bestCandidate.distanceMeters / 1000.0;
        int durationMinutes = (int) Math.ceil(bestCandidate.durationSeconds / 60.0);

        titleText.setText("🚑 Fastest Ambulance Found");
        statusText.setText("5 ambulances nearby • Best road ETA selected");
        routeInfoText.setText(
                "Ambulance "
                        + bestCandidate.ambulanceNumber
                        + " • Distance: "
                        + String.format("%.2f", distanceKm)
                        + " km  •  ETA: "
                        + durationMinutes
                        + " min"
        );

        mapView.invalidate();
    }

    private ArrayList<GeoPoint> generateRandomAmbulancesNearUser(GeoPoint center, int count) {
        ArrayList<GeoPoint> ambulances = new ArrayList<>();
        Random random = new Random();

        for (int i = 0; i < count; i++) {
            double randomLatOffset = (random.nextDouble() - 0.5) / 100;
            double randomLonOffset = (random.nextDouble() - 0.5) / 100;

            double ambulanceLat = center.getLatitude() + randomLatOffset;
            double ambulanceLon = center.getLongitude() + randomLonOffset;

            ambulances.add(new GeoPoint(ambulanceLat, ambulanceLon));
        }

        return ambulances;
    }

    private ArrayList<GeoPoint> generateRandomHospitalsNearUser(GeoPoint center, int count) {
        ArrayList<GeoPoint> hospitals = new ArrayList<>();
        Random random = new Random();

        for (int i = 0; i < count; i++) {
            double randomLatOffset = (random.nextDouble() - 0.5) / 70;
            double randomLonOffset = (random.nextDouble() - 0.5) / 70;

            double hospitalLat = center.getLatitude() + randomLatOffset;
            double hospitalLon = center.getLongitude() + randomLonOffset;

            hospitals.add(new GeoPoint(hospitalLat, hospitalLon));
        }

        return hospitals;
    }

    private void showHospitals() {
        ArrayList<GeoPoint> hospitals = generateRandomHospitalsNearUser(userPoint, 5);

        for (int i = 0; i < hospitals.size(); i++) {
            Marker hospitalMarker = createHospitalMarker(hospitals.get(i), "Hospital " + (i + 1));
            hospitalMarkers.add(hospitalMarker);
            mapView.getOverlays().add(hospitalMarker);
        }

        hospitalsVisible = true;
        showHospitalsButton.setText("Hide Hospitals");
        statusText.setText("5 ambulances nearby • 5 hospitals shown");
        Toast.makeText(this, "Nearby hospitals shown", Toast.LENGTH_SHORT).show();
        mapView.invalidate();
    }

    private void hideHospitals() {
        for (Marker marker : hospitalMarkers) {
            mapView.getOverlays().remove(marker);
        }

        hospitalMarkers.clear();
        hospitalsVisible = false;
        showHospitalsButton.setText("Show Hospitals");
        statusText.setText("5 ambulances nearby • Hospitals hidden");
        Toast.makeText(this, "Hospitals hidden", Toast.LENGTH_SHORT).show();
        mapView.invalidate();
    }

    private Marker createHospitalMarker(GeoPoint point, String title) {
        Marker marker = new Marker(mapView);
        marker.setPosition(point);
        marker.setAnchor(
                Marker.ANCHOR_CENTER,
                Marker.ANCHOR_CENTER
        );
        marker.setTitle("✚ " + title);
        marker.setIcon(createRedCrossIcon());
        return marker;
    }

    private BitmapDrawable createRedCrossIcon() {
        int size = 80;

        Bitmap bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);

        Paint circlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        circlePaint.setColor(Color.WHITE);
        circlePaint.setStyle(Paint.Style.FILL);
        canvas.drawCircle(size / 2f, size / 2f, 36f, circlePaint);

        Paint outlinePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        outlinePaint.setColor(Color.RED);
        outlinePaint.setStyle(Paint.Style.STROKE);
        outlinePaint.setStrokeWidth(5f);
        canvas.drawCircle(size / 2f, size / 2f, 36f, outlinePaint);

        Paint crossPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        crossPaint.setColor(Color.RED);
        crossPaint.setTextSize(50f);
        crossPaint.setTypeface(Typeface.DEFAULT_BOLD);
        crossPaint.setTextAlign(Paint.Align.CENTER);

        Paint.FontMetrics fontMetrics = crossPaint.getFontMetrics();
        float x = size / 2f;
        float y = size / 2f - (fontMetrics.ascent + fontMetrics.descent) / 2;

        canvas.drawText("+", x, y, crossPaint);

        return new BitmapDrawable(getResources(), bitmap);
    }

    private void addUserLocationDot(GeoPoint point) {
        Polygon userDot = new Polygon(mapView);

        userDot.setPoints(Polygon.pointsAsCircle(point, 25.0));
        userDot.getFillPaint().setColor(Color.RED);
        userDot.getOutlinePaint().setColor(Color.WHITE);
        userDot.getOutlinePaint().setStrokeWidth(5f);
        userDot.setTitle("Your Location");

        mapView.getOverlays().add(userDot);
    }

    private void addAmbulanceMarker(GeoPoint point, String title, boolean isNearest) {
        Marker marker = new Marker(mapView);
        marker.setPosition(point);
        marker.setAnchor(
                Marker.ANCHOR_CENTER,
                Marker.ANCHOR_CENTER
        );

        if (isNearest) {
            marker.setTitle("🚑 " + title + " - Recommended");
            marker.setIcon(createAmbulanceIcon(true));
        } else {
            marker.setTitle(title);
            marker.setIcon(createAmbulanceIcon(false));
        }

        mapView.getOverlays().add(marker);
    }

    private BitmapDrawable createAmbulanceIcon(boolean isNearest) {
        int size = isNearest ? 92 : 72;

        Bitmap bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);

        Paint circlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        circlePaint.setColor(isNearest ? Color.rgb(211, 47, 47) : Color.rgb(25, 118, 210));
        circlePaint.setStyle(Paint.Style.FILL);
        canvas.drawCircle(size / 2f, size / 2f, size / 2.4f, circlePaint);

        Paint outlinePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        outlinePaint.setColor(Color.WHITE);
        outlinePaint.setStyle(Paint.Style.STROKE);
        outlinePaint.setStrokeWidth(isNearest ? 7f : 5f);
        canvas.drawCircle(size / 2f, size / 2f, size / 2.4f, outlinePaint);

        Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        textPaint.setColor(Color.WHITE);
        textPaint.setTextSize(isNearest ? 42f : 32f);
        textPaint.setTypeface(Typeface.DEFAULT_BOLD);
        textPaint.setTextAlign(Paint.Align.CENTER);

        Paint.FontMetrics fontMetrics = textPaint.getFontMetrics();
        float x = size / 2f;
        float y = size / 2f - (fontMetrics.ascent + fontMetrics.descent) / 2;

        canvas.drawText("A", x, y, textPaint);

        return new BitmapDrawable(getResources(), bitmap);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (mapView != null) {
            mapView.onResume();
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (mapView != null) {
            mapView.onPause();
        }
    }
}