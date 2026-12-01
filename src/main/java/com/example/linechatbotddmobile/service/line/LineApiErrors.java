package com.example.linechatbotddmobile.service.line;

import com.linecorp.bot.client.base.exception.AbstractLineClientException;
import com.linecorp.bot.messaging.client.MessagingApiClientException;

import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;

/**
 * แปลง error จาก LINE Messaging API เป็นข้อความสั้นที่อ่านใน log แล้วรู้สาเหตุทันที
 * เช่น "HTTP 429 You have reached your monthly limit." (โควตาข้อความ push ของเดือนหมด)
 */
public final class LineApiErrors {

    private LineApiErrors() {
    }

    public static String describe(Throwable error) {
        Throwable cause = unwrap(error);
        if (cause instanceof MessagingApiClientException apiError) {
            String details = apiError.getDetails() == null || apiError.getDetails().isEmpty()
                    ? ""
                    : " details=" + apiError.getDetails();
            return "HTTP " + apiError.getCode() + " " + apiError.getError() + details
                    + " (requestId=" + apiError.getRequestId() + ")";
        }
        if (cause instanceof AbstractLineClientException lineError) {
            return "HTTP " + lineError.getCode() + " " + lineError.getMessage();
        }
        if (cause instanceof TimeoutException) {
            return "LINE ไม่ตอบภายในเวลาที่กำหนด (timeout)";
        }
        return cause.getClass().getSimpleName() + ": " + cause.getMessage();
    }

    private static Throwable unwrap(Throwable error) {
        Throwable current = error;
        while ((current instanceof ExecutionException || current instanceof CompletionException)
                && current.getCause() != null) {
            current = current.getCause();
        }
        return current;
    }
}
