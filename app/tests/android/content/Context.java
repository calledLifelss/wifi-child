package android.content;

public class Context {
  public static final int MODE_PRIVATE = 0;
  private final SharedPreferences prefs = new SharedPreferences();

  public SharedPreferences getSharedPreferences(String name, int mode) {
    if (!"wifi".equals(name) || mode != MODE_PRIVATE) throw new AssertionError(name);
    return prefs;
  }

  public Object getContentResolver() { return null; }
}
