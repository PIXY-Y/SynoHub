package com.synohub;

import android.content.*;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/** Test-APK process: platform Java only; no access to user files. */
public final class IncomingFixtureProvider extends ContentProvider {
    public boolean onCreate(){return true;}
    public String getType(Uri u){return "seed".equals(u.getLastPathSegment()) ? "application/x-bittorrent" : "application/octet-stream";}
    public Cursor query(Uri u,String[] cols,String sel,String[] args,String order){
        MatrixCursor c=new MatrixCursor(new String[]{OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE});
        c.addRow(new Object[]{"seed".equals(u.getLastPathSegment())?"from-file-manager":u.getLastPathSegment(),17});
        return c;
    }
    public ParcelFileDescriptor openFile(Uri u,String mode)throws FileNotFoundException {
        String name=u.getLastPathSegment();
        if (!mode.equals("r") || (!"a.bin".equals(name) && !"b.bin".equals(name)))throw new FileNotFoundException();
        try {
            ParcelFileDescriptor[] pipe=ParcelFileDescriptor.createPipe();
            try(OutputStream os=new ParcelFileDescriptor.AutoCloseOutputStream(pipe[1])){
                os.write(("from-"+name+"!!!!!!!").getBytes(StandardCharsets.UTF_8));
            }
            return pipe[0];
        }catch(IOException ex){throw new FileNotFoundException();}
    }
    public Bundle call(String method,String arg,Bundle extras) {
        Context c=getContext();
        String self=c.getPackageName();
        if(!self.endsWith(".test"))throw new IllegalStateException();
        String target=self.substring(0,self.length()-5);
        for(String name:new String[]{"a.bin","b.bin","seed","example.torrent"}){
            Uri u=Uri.parse("content://"+self+".incomingfixture/"+name);
            if("grant".equals(method))c.grantUriPermission(target,u,Intent.FLAG_GRANT_READ_URI_PERMISSION);
            else c.revokeUriPermission(u,Intent.FLAG_GRANT_READ_URI_PERMISSION);
        }
        return new Bundle();
    }
    public Uri insert(Uri u,ContentValues v){throw new UnsupportedOperationException();}
    public int delete(Uri u,String s,String[] a){throw new UnsupportedOperationException();}
    public int update(Uri u,ContentValues v,String s,String[] a){throw new UnsupportedOperationException();}
}
