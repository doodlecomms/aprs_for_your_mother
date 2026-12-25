# Bluetooth serial on some phones needs the hidden createRfcommSocket(int), called by reflection.
-keepclassmembers class android.bluetooth.BluetoothDevice { *; }
