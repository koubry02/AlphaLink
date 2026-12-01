package android.database;
public interface Cursor {
    int getColumnIndex(String name);
    String[] getColumnNames();
    String getColumnName(int i);
    int getColumnCount();
    int getCount();
    boolean moveToNext();
    boolean moveToFirst();
    String getString(int i);
    long getLong(int i);
    void close();
}
