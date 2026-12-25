package com.rikkei.oms.worker;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rikkei.oms.config.AwsProperties;
import com.rikkei.oms.event.OrderCreatedEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.DeleteMessageRequest;
import software.amazon.awssdk.services.sqs.model.Message;
import software.amazon.awssdk.services.sqs.model.ReceiveMessageRequest;

import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

@Slf4j
@Component
@RequiredArgsConstructor
public class NotificationWorker {

    private final SqsClient sqsClient;
    private final AwsProperties awsProperties;
    private final ObjectMapper objectMapper;

    // Bộ nhớ lưu các orderId đã gửi thông báo thành công (Idempotent Consumer)
    private final Set<Long> processedOrderIds = ConcurrentHashMap.newKeySet();

    @Scheduled(fixedDelay = 2000)
    public void pollOrderEvents() {
        ReceiveMessageRequest receiveRequest = ReceiveMessageRequest.builder()
                .queueUrl(awsProperties.sqs().orderEventsQueueUrl())
                .waitTimeSeconds(awsProperties.sqs().waitTimeSeconds())
                .maxNumberOfMessages(awsProperties.sqs().maxNumberOfMessages())
                .build();

        List<Message> messages = sqsClient.receiveMessage(receiveRequest).messages();

        for (Message message : messages) {
            processSingleMessage(message);
        }
    }

    private void processSingleMessage(Message message) {
        try {
            OrderCreatedEvent event = objectMapper.readValue(message.body(), OrderCreatedEvent.class);

            // Idempotency Check: Nếu SQS giao trùng message (At-least-once), bỏ qua việc gửi lại thông báo
            if (!processedOrderIds.add(event.orderId())) {
                log.warn("[SQS Worker] Duplicate event detected for orderId={}, skipping notification", event.orderId());
                deleteMessage(message);
                return;
            }

            // Mô phỏng gửi email / thông báo cho khách hàng
            log.info("[NOTIFICATION] Sending order confirmation to customerId={} for orderId={}, totalAmount={}, invoiceS3Key={}",
                    event.customerId(), event.orderId(), event.totalAmount(), event.invoiceS3Key());

            // Xác nhận xử lý thành công -> Xóa message khỏi SQS để không bị retry
            deleteMessage(message);

        } catch (Exception ex) {
            // KHÔNG gọi deleteMessage khi lỗi -> Sau hết VisibilityTimeout (30s), SQS sẽ tự động cho retry.
            // Nếu lỗi quá 3 lần (maxReceiveCount=3), SQS sẽ tự đẩy sang oms-order-events-dlq.
            log.error("[SQS Worker] Failed to process messageId={}, will retry after visibility timeout. Error: {}",
                    message.messageId(), ex.getMessage(), ex);
        }
    }

    private void deleteMessage(Message message) {
        DeleteMessageRequest deleteRequest = DeleteMessageRequest.builder()
                .queueUrl(awsProperties.sqs().orderEventsQueueUrl())
                .receiptHandle(message.receiptHandle())
                .build();
        sqsClient.deleteMessage(deleteRequest);
        log.debug("[SQS Worker] Deleted messageId={} from queue", message.messageId());
    }
}
