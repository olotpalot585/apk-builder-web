package com.apkbuilder.web;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * নির্ভরতাহীন ইমেইল পাঠানোর ব্যবস্থা — Gmail SMTP + STARTTLS।
 * mail.user = Gmail address, mail.password = Gmail **App Password**
 * (https://myaccount.google.com/apppasswords থেকে বানাতে হয়; সাধারণ password চলবে না)।
 */
public class Mailer {

    private static final String HOST = "smtp.gmail.com";
    private static final int PORT = 587;

    private final String user;
    private final String pass;
    private final String from;

    public Mailer(String user, String pass, String from) {
        this.user = user;
        this.pass = pass;
        this.from = (from == null || from.isBlank()) ? user : from;
    }

    public boolean enabled() {
        return user != null && !user.isBlank() && pass != null && !pass.isBlank();
    }

    /** ইমেইল পাঠায়; transient failure-এ ৩ বার চেষ্টা করে। কোনো secret log করে না। */
    public boolean send(String to, String subject, String body) {
        if (!enabled()) return false;
        String last = "unknown error";
        for (int attempt = 1; attempt <= 3; attempt++) {
            try {
                Socket sock = new Socket(HOST, PORT);
            sock.setSoTimeout(30_000);
            BufferedReader in = reader(sock);
            PrintWriter out = writer(sock);

            expect(in, "220");
            out.print("EHLO apkbuilder\r\n"); out.flush();
            ehlo(in);

            out.print("STARTTLS\r\n"); out.flush();
            expect(in, "220");

            SSLSocketFactory sslFactory =
                    (SSLSocketFactory) SSLSocketFactory.getDefault();
            SSLSocket ssl = (SSLSocket) sslFactory.createSocket(sock, HOST, PORT, true);
            ssl.startHandshake();
            in = reader(ssl);
            out = writer(ssl);

            out.print("EHLO apkbuilder\r\n"); out.flush();
            ehlo(in);

            out.print("AUTH LOGIN\r\n"); out.flush();
            expect(in, "334");
            out.print(Base64.getEncoder().encodeToString(user.getBytes(StandardCharsets.UTF_8)) + "\r\n"); out.flush();
            expect(in, "334");
            out.print(Base64.getEncoder().encodeToString(pass.getBytes(StandardCharsets.UTF_8)) + "\r\n"); out.flush();
            String auth = in.readLine();
            if (auth == null || !auth.startsWith("235")) {
                // raw SMTP line কখনো log করব না — শুধু status code
                String code = auth == null ? "no response" : auth.substring(0, Math.min(3, auth.length()));
                throw new IOException("SMTP authentication failed (code " + code
                        + ") — check the Gmail App Password and 2-Step Verification");
            }

            out.print("MAIL FROM:<" + from + ">\r\n"); out.flush();
            expect(in, "250");
            out.print("RCPT TO:<" + to + ">\r\n"); out.flush();
            expect(in, "250");
            out.print("DATA\r\n"); out.flush();
            expect(in, "354");

            String bodyB64 = Base64.getMimeEncoder().encodeToString(body.getBytes(StandardCharsets.UTF_8));
            out.print("From: Bongo APK Builder <" + from + ">\r\n");
            out.print("To: <" + to + ">\r\n");
            out.print("Subject: =?UTF-8?B?" + Base64.getEncoder().encodeToString(subject.getBytes(StandardCharsets.UTF_8)) + "?=\r\n");
            out.print("MIME-Version: 1.0\r\n");
            out.print("Content-Type: text/plain; charset=UTF-8\r\n");
            out.print("Content-Transfer-Encoding: base64\r\n");
            out.print("\r\n");
            for (int i = 0; i < bodyB64.length(); i += 76) {
                out.print(bodyB64.substring(i, Math.min(bodyB64.length(), i + 76)) + "\r\n");
            }
            out.print(".\r\n");
            out.flush();
            expect(in, "250");

            out.print("QUIT\r\n"); out.flush();
            ssl.close();
            return true;
        } catch (java.net.SocketTimeoutException e) {
            last = "SMTP timeout — smtp.gmail.com:587 ব্লক হতে পারে";
        } catch (java.net.ConnectException e) {
            last = "smtp.gmail.com:587-এ connect করা যায়নি";
        } catch (Exception e) {
            last = e.getMessage() == null ? "SMTP error" : e.getMessage();
        }
        if (attempt < 3) {
            try { Thread.sleep(1000L * attempt); }
            catch (InterruptedException ie) { Thread.currentThread().interrupt(); return false; }
        }
        }
        System.err.println("⚠️ Mail পাঠানো যায়নি (" + to + "): " + last);
        return false;
    }

    private static BufferedReader reader(Socket s) throws IOException {
        return new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.ISO_8859_1));
    }

    private static PrintWriter writer(Socket s) throws IOException {
        return new PrintWriter(new OutputStreamWriter(s.getOutputStream(), StandardCharsets.ISO_8859_1), false);
    }

    /** "250-..." লাইনগুলো পড়ে শেষ "250 ..." পর্যন্ত। */
    private static void ehlo(BufferedReader in) throws IOException {
        while (true) {
            String line = in.readLine();
            if (line == null) throw new IOException("SMTP connection closed");
            if (line.length() > 3 && line.charAt(3) == ' ') break;
        }
    }

    private static void expect(BufferedReader in, String code) throws IOException {
        String line = in.readLine();
        if (line == null || !line.startsWith(code)) {
            throw new IOException("Unexpected SMTP response (expected " + code + "): " + line);
        }
    }
}
