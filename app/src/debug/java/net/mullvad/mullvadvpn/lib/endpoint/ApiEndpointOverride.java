package net.mullvad.mullvadvpn.lib.endpoint;
import android.os.*;
/** Gleicher Aufbau wie die Klasse in Mullvads Testversion, damit sie sich uebergeben laesst. */
public class ApiEndpointOverride implements Parcelable {
    public ApiEndpointOverride() { }
    @Override public int describeContents() { return 0; }
    @Override public void writeToParcel(Parcel p, int f) { p.writeString("10.0.2.2"); p.writeString("10.0.2.2"); p.writeInt(8080); p.writeInt(1); p.writeInt(1); p.writeString(""); }
    public static final Creator<ApiEndpointOverride> CREATOR = new Creator<>() {
        public ApiEndpointOverride createFromParcel(Parcel p) { return new ApiEndpointOverride(); }
        public ApiEndpointOverride[] newArray(int n) { return new ApiEndpointOverride[n]; }
    };
}
