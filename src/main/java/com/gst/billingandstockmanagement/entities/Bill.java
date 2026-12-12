package com.gst.billingandstockmanagement.entities;

import java.time.LocalDate;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonIgnore;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import lombok.EqualsAndHashCode;
import lombok.ToString;

@Getter
@Setter
@EqualsAndHashCode(onlyExplicitlyIncluded = true)
@ToString(exclude = {"user", "billItems"})
@Entity
@Table(name = "bill")
public class Bill {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	@EqualsAndHashCode.Include
	private Long id;

	@ManyToOne
	@JoinColumn(name = "user_id")
	@JsonIgnore
	private User user;

	private String purchaserName;
	private String dl1;
	private String dl2;
	private String gstin;
	private String phoneNo;
	private LocalDate invoiceDate;

	private Double totalAmount;

	@Column(nullable = false, columnDefinition = "boolean default false")
	private boolean paid = false;

	@OneToMany(mappedBy = "bill", cascade = CascadeType.REMOVE)
	@JsonIgnore
	private List<BillItems> billItems;

	@JsonIgnore
	@ManyToOne(fetch = FetchType.LAZY)
	@JoinColumn(name = "purchaser_id", nullable = true)
	private Purchaser purchaser;

	@Column(nullable = false, columnDefinition = "boolean default false")
	private boolean reverted = false;
}

