package com.gst.billingandstockmanagement.services.stock;

import com.gst.billingandstockmanagement.dto.InventoryValueDTO;
import com.gst.billingandstockmanagement.dto.StockDTO;
import com.gst.billingandstockmanagement.dto.SearchRequest;
import com.gst.billingandstockmanagement.entities.Product;
import com.gst.billingandstockmanagement.entities.Stock;
import com.gst.billingandstockmanagement.entities.User;
import com.gst.billingandstockmanagement.entities.StockLog;
import com.gst.billingandstockmanagement.repository.ProductRepository;
import com.gst.billingandstockmanagement.repository.StockRepository;
import com.gst.billingandstockmanagement.repository.UserRepository;
import com.gst.billingandstockmanagement.repository.StockLogRepository;
import com.gst.billingandstockmanagement.services.email.EmailService;
import com.gst.billingandstockmanagement.utils.PaginationUtils;
import com.gst.billingandstockmanagement.specifications.SpecificationBuilder;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;
import java.util.stream.Collectors;

import jakarta.persistence.EntityNotFoundException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.security.access.AccessDeniedException;

@Service
public class StockServiceImpl implements StockService {
    @Autowired
    private StockRepository stockRepository;
    
    @Autowired
	ProductRepository productRepository;
    
    @Autowired
    UserRepository userRepository;

    @Autowired
    private StockLogRepository stockLogRepository;

    @Autowired
    private EmailService emailService;

    @Value("${app.client.dashboard-url:http://localhost:4200/user/dashboard}")
    private String dashboardUrl;

    @Override
    public StockDTO getStockById(Long stockId) {
        Stock stock = stockRepository.findById(stockId)
                .orElseThrow(() -> new RuntimeException("Stock not found"));

        StockDTO dto = new StockDTO();
        dto.setId(stock.getId());
        dto.setUserId(stock.getUser().getId());
        dto.setProductId(stock.getProduct().getId());
        dto.setBatchNo(stock.getBatchNo());
        dto.setExpiryDate(stock.getExpiryDate());
        dto.setQuantity(stock.getQuantity());
        dto.setMrp(stock.getMrp());
        dto.setCostRate(stock.getCostRate());
        return dto;
    }

    @Override
    @Transactional
    public StockDTO addStock(StockDTO stockDTO) {
        User user = userRepository.findById(stockDTO.getUserId())
                .orElseThrow(() -> new RuntimeException("User not found"));
        Product product = productRepository.findByIdForUpdate(stockDTO.getProductId())
                .orElseThrow(() -> new RuntimeException("Product not found"));

        Double costRate = stockDTO.getCostRate();
        if (costRate != null && (costRate < 0 || !Double.isFinite(costRate))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Cost per unit cannot be negative");
        }

        List<Stock> matchingStocks = stockRepository
                .findAllByUserAndProductAndBatchNoAndExpiryDateAndMrp(
                        user, product, stockDTO.getBatchNo(), stockDTO.getExpiryDate(), stockDTO.getMrp()
                );

        if (matchingStocks.size() > 1) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Duplicate stock batches detected for product " + product.getId()
                            + " and batch " + stockDTO.getBatchNo() + ". Resolve duplicates before retrying."
            );
        }

        Stock existingStock = matchingStocks.isEmpty() ? null : matchingStocks.get(0);

        Stock savedStock;
        if (existingStock != null) {
            // Lock the row: the cost average below reads and rewrites the quantity
            Stock locked = stockRepository.findByIdForUpdate(existingStock.getId())
                    .orElseThrow(() -> new RuntimeException("Stock not found"));

            int oldQty = locked.getQuantity();
            int addedQty = stockDTO.getQuantity();

            if (costRate != null) {
                Double oldCost = locked.getCostRate();
                if (oldCost != null && oldQty > 0) {
                    // Weighted average of what is on the shelf and what was just added
                    locked.setCostRate(round4((oldQty * oldCost + addedQty * costRate) / (oldQty + addedQty)));
                } else {
                    // The batch had no known cost, so it takes the cost entered now
                    locked.setCostRate(round4(costRate));
                }
            }
            locked.setQuantity(oldQty + addedQty);
            savedStock = stockRepository.save(locked);
        } else {
            Stock stock = new Stock();
            stock.setUser(user);
            stock.setProduct(product);
            stock.setQuantity(stockDTO.getQuantity());
            stock.setBatchNo(stockDTO.getBatchNo());
            stock.setExpiryDate(stockDTO.getExpiryDate());
            stock.setMrp(stockDTO.getMrp());
            stock.setCostRate(costRate != null ? round4(costRate) : null);
            savedStock = stockRepository.save(stock);
        }
        return mapToDTO(savedStock);
    }

    @Override
    public List<Stock> getStockByUser(User user) {
        return stockRepository.findByUser(user);
    }

    @Override
    @Transactional
    public void updateStock(StockDTO stockDTO) {
        Stock stock = stockRepository.findById(stockDTO.getId())
                .orElseThrow(() -> new RuntimeException("Stock not found"));

        if (!stock.getUser().getId().equals(stockDTO.getUserId())) {
            throw new RuntimeException("Unauthorized stock update");
        }

        Product product = productRepository.findByIdForUpdate(stockDTO.getProductId())
                .orElseThrow(() -> new RuntimeException("Product not found"));

        stock.setProduct(product);
        stock.setBatchNo(stockDTO.getBatchNo());
        stock.setExpiryDate(stockDTO.getExpiryDate());
        if (stockDTO.getMrp() != null) {
            stock.setMrp(stockDTO.getMrp());
        }
        if (stockDTO.getCostRate() != null) {
            if (stockDTO.getCostRate() < 0 || !Double.isFinite(stockDTO.getCostRate())) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Cost per unit cannot be negative");
            }
            stock.setCostRate(round4(stockDTO.getCostRate()));
        }
        stock.setQuantity(stockDTO.getQuantity());
        stockRepository.save(stock);
    }

    @Override
    public void deleteStock(Long stockId) {
        if (!stockRepository.existsById(stockId)) {
            throw new EntityNotFoundException("Stock not found with id: " + stockId);
        }
        stockRepository.deleteById(stockId);
    }

    @Override
    public Page<Stock> searchWithPagination(SearchRequest request) {
        SpecificationBuilder<Stock> builder = new SpecificationBuilder<>();
        List<String> fields = List.of("batchNo", "product.name", "product.HSN");
        Pageable pageable = PaginationUtils.getPageable(request);

        Specification<Stock> spec = builder.build(request.getSearchText(), fields, request.getFilters());
        spec = builder.withFetch(spec, "product");
        spec = spec.and((root, query, cb) -> cb.greaterThan(root.get("quantity"), 0));

        return stockRepository.findAll(spec, pageable);
    }

    @Override
    public InventoryValueDTO getTotalInventoryValue(Long userId) {
        if (!userRepository.existsById(userId)) {
            throw new RuntimeException("User not found");
        }
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Kolkata"));
        Double active = stockRepository.calculateActiveInventoryValueForUser(userId, today);
        Double expired = stockRepository.calculateExpiredInventoryValueForUser(userId, today);
        return new InventoryValueDTO(active, expired);
    }

    @Scheduled(cron = "0 0 9 * * *", zone = "Asia/Kolkata")
    @Transactional
    public void sendExpiryAlerts() {
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Kolkata"));
        LocalDate thirtyDaysFromNow = today.plusDays(30);

        List<Stock> nearExpiry = stockRepository
                .findByExpiryDateBetweenAndLastExpiryNotificationDateIsNull(today, thirtyDaysFromNow);

        List<Stock> alreadyExpired = stockRepository
                .findByExpiryDateBeforeAndExpiredNotificationDateIsNull(today);

        if (nearExpiry.isEmpty() && alreadyExpired.isEmpty()) return;

        Map<User, List<Stock>> nearMap = nearExpiry.stream()
                .collect(Collectors.groupingBy(Stock::getUser));

        Map<User, List<Stock>> expiredMap = alreadyExpired.stream()
                .collect(Collectors.groupingBy(Stock::getUser));

        Set<User> allUsers = new HashSet<>(nearMap.keySet());
        allUsers.addAll(expiredMap.keySet());

        allUsers.forEach(user -> {
            List<Stock> userNear = nearMap.getOrDefault(user, Collections.emptyList());
            List<Stock> userExpired = expiredMap.getOrDefault(user, Collections.emptyList());

            sendCombinedEmail(user, userNear, userExpired);

            Date now = new Date();
            userNear.forEach(s -> s.setLastExpiryNotificationDate(now));
            userExpired.forEach(s -> s.setExpiredNotificationDate(now));

            stockRepository.saveAll(userNear);
            stockRepository.saveAll(userExpired);
        });
    }

    private void sendCombinedEmail(User user, List<Stock> near, List<Stock> expired) {
        StringBuilder content = new StringBuilder();
        DateTimeFormatter fmt = DateTimeFormatter.ofPattern("MM/yyyy");

        content.append("<h2 style='margin:0 0 20px; font-size:24px; font-weight:800; color:#000;'>Inventory Status Alert</h2>");
        content.append("<p style='margin:0 0 16px; font-size:15px; color:#333; line-height:1.6;'>Hello ").append(user.getFirstname()).append(",</p>");
        content.append("<p style='margin:0 0 20px; font-size:15px; color:#333; line-height:1.6;'>We detected items in your stock that require immediate attention:</p>");

        if (!expired.isEmpty()) {
            content.append("<div style='margin-bottom:30px;'>");
            content.append("<h3 style='color:#c92a2a; font-size:16px; margin-bottom:10px;'>🚨 Already Expired</h3>");
            content.append(buildTable(expired, fmt, true));
            content.append("</div>");
        }

        if (!near.isEmpty()) {
            content.append("<div style='margin-bottom:30px;'>");
            content.append("<h3 style='color:#e67e22; font-size:16px; margin-bottom:10px;'>⚠️ Expiring Soon (Within 30 Days)</h3>");
            content.append(buildTable(near, fmt, false));
            content.append("</div>");
        }

        /* CTA Button */
        content.append("<table role='presentation' width='100%' style='margin:30px 0;'>")
                .append("<tr><td align='center'>")
                .append("<a href='").append(dashboardUrl).append("' ")
                .append("style='display:inline-block; background:linear-gradient(135deg,#48e3cc 0%,#36c5b0 100%);")
                .append("color:#000; padding:16px 40px; text-decoration:none; border-radius:12px; ")
                .append("font-weight:700; font-size:16px; box-shadow:0 4px 15px rgba(72,227,204,0.3);'>")
                .append("Manage Stock Dashboard</a>")
                .append("</td></tr></table>");

        String finalBody = wrapInTemplate(content.toString());
        emailService.sendEmail(user.getEmail(), "Stock Alert: Expired & Near Expiry Items - GST Medicose", finalBody);
    }

    private String buildTable(List<Stock> stocks, DateTimeFormatter fmt, boolean isCritical) {
        String accentColor = isCritical ? "#c92a2a" : "#e67e22";
        StringBuilder table = new StringBuilder("<table width='100%' cellspacing='0' cellpadding='0' style='border:1px solid #eee; border-radius:8px; overflow:hidden;'>")
                .append("<tr style='background-color:#f9f9f9;'>")
                .append("<th align='left' style='padding:12px; font-size:12px; color:#999; text-transform:uppercase;'>Product</th>")
                .append("<th align='left' style='padding:12px; font-size:12px; color:#999; text-transform:uppercase;'>Batch</th>")
                .append("<th align='left' style='padding:12px; font-size:12px; color:#999; text-transform:uppercase;'>Expiry</th>")
                .append("</tr>");

        for (Stock s : stocks) {
            table.append("<tr>")
                    .append("<td style='padding:12px; border-top:1px solid #eee; font-size:14px; font-weight:600;'>").append(s.getProduct().getName()).append("</td>")
                    .append("<td style='padding:12px; border-top:1px solid #eee; font-size:14px; color:#666;'>").append(s.getBatchNo()).append("</td>")
                    .append("<td style='padding:12px; border-top:1px solid #eee; font-size:14px; font-weight:700; color:").append(accentColor).append(";'>")
                    .append(s.getExpiryDate().format(fmt)).append("</td>")
                    .append("</tr>");
        }
        table.append("</table>");
        return table.toString();
    }

    private String wrapInTemplate(String content) {
        String uniqueId = UUID.randomUUID().toString();
        String formattedDateTime = LocalDateTime.now().format(DateTimeFormatter.ofPattern("EEEE, MMMM dd, yyyy 'at' hh:mm:ss a"));

        return "<!DOCTYPE html><html><head><meta charset='UTF-8'><meta name='viewport' content='width=device-width, initial-scale=1.0'></head>" +
                "<body style='margin:0; padding:0; background-color:#efefef; font-family:-apple-system, BlinkMacSystemFont, \"Segoe UI\", Roboto, Arial, sans-serif;'>" +
                "<div style='display:none; max-height:0; overflow:hidden;'>Inventory update from GST Medicose. Security ID: " + uniqueId + "</div>" +
                "<table role='presentation' width='100%' cellspacing='0' cellpadding='0' style='background-color:#f4f7f6;'>" +
                "<tr><td align='center' style='padding:40px 10px;'>" +
                "<div style='max-width:600px; width:100%; background:#ffffff; border-radius:16px; box-shadow:0 4px 20px rgba(0,0,0,0.05); border:1px solid #e1e8e5; overflow:hidden;'>" +

                /* Header */
                "<table role='presentation' width='100%' cellspacing='0' cellpadding='0'><tr>" +
                "<td bgcolor='#121212' align='center' style='padding:45px 20px;'>" +
                "<h1 style='margin:0; font-size:32px; font-weight:800; color:#ffffff;'>GST <span style='color:#48e3cc;'>Medicose</span></h1>" +
                "<p style='margin:10px 0 0; font-size:12px; color:#cccccc;'>Management System</p></td></tr></table>" +

                /* Content Area */
                "<div style='padding:40px 30px;'>" + content + "</div>" +

                /* Footer */
                "<div style='background:#fafafa; padding:40px; text-align:center; border-top:1px solid #f0f0f0;'>" +
                "<p style='margin:0 0 10px; font-size:13px; color:#666;'>Need help? Contact us at <a href='mailto:gstmedicose+support@gmail.com' style='color:#48e3cc; text-decoration:none; font-weight:600'>gstmedicose+support@gmail.com</a></p>" +
                "<p style='margin:0; font-size:12px; color:#bbb;'>Report generated on: " + formattedDateTime + " | ID: " + uniqueId.substring(0, 8) + "<br>&copy; 2026 GST Medicose. All Rights Reserved.</p>" +
                "</div></div></td></tr></table></body></html>";
    }

    private StockDTO mapToDTO(Stock stock) {
        StockDTO dto = new StockDTO();
        dto.setId(stock.getId()); // The critical ID needed by Angular!
        dto.setUserId(stock.getUser().getId());
        dto.setProductId(stock.getProduct().getId());
        dto.setQuantity(stock.getQuantity());
        dto.setBatchNo(stock.getBatchNo());
        dto.setExpiryDate(stock.getExpiryDate());
        dto.setMrp(stock.getMrp());
        dto.setCostRate(stock.getCostRate());
        return dto;
    }

    @Override
    @Transactional(readOnly = true)
    public Page<Stock> getMissingCostStock(Long userId, Pageable pageable) {
        return stockRepository.findMissingCost(userId, LocalDate.now(ZoneId.of("Asia/Kolkata")), pageable);
    }

    @Override
    @Transactional
    public void updateStockCost(Long stockId, Long userId, Double costRate) {
        if (costRate == null || !Double.isFinite(costRate) || costRate < 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Enter a valid cost per unit (0 or more)");
        }
        Stock stock = stockRepository.findByIdForUpdate(stockId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Stock not found"));
        if (!stock.getUser().getId().equals(userId)) {
            throw new AccessDeniedException("You do not have access to this stock.");
        }

        Double previous = stock.getCostRate();
        stock.setCostRate(round4(costRate));
        stockRepository.save(stock);

        StockLog log = new StockLog();
        log.setStock(stock);
        log.setAction("UPDATE");
        log.setNotes(previous == null
                ? String.format(Locale.ROOT, "Cost set to ₹%.2f/unit", costRate)
                : String.format(Locale.ROOT, "Cost changed from ₹%.2f to ₹%.2f/unit", previous, costRate));
        log.setTimestamp(LocalDateTime.now());
        stockLogRepository.save(log);
    }

    private static double round4(double v) {
        return Math.round(v * 10000.0) / 10000.0;
    }
}